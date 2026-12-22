// AereiRadar receiver core.
// Copyright (c) 2026 Pietro Mezzaroba. GPL-2.0-or-later, like the decoder it drives.
#include "dump1090.h"
#include "core.h"

#include <stdarg.h>
#include <sys/resource.h>

#ifndef CORE_NO_RTLSDR
#include "rtl-sdr.h"
#endif

struct _Modes Modes;

// The decoder state (Modes, the aircraft list) belongs to whoever holds this.
static pthread_mutex_t decoder_lock = PTHREAD_MUTEX_INITIALIZER;
// Serialises start/stop.
static pthread_mutex_t control_lock = PTHREAD_MUTEX_INITIALIZER;

static atomic_int state = CORE_STOPPED;
static bool initialised;
static bool threads_up;
static pthread_t reader_tid, decoder_tid;
static char last_error[256] = "";

static FILE *iq_file;
static bool file_realtime;
static uint64_t virtual_now;   // clock used when a file is decoded faster than real time

static iq_convert_fn converter;
static struct converter_state *converter_state;

static uint64_t sample_counter;
static unsigned dropped;
static atomic_ullong dropped_total;

static void set_error(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void set_error(const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(last_error, sizeof last_error, fmt, ap);
    va_end(ap);
    fprintf(stderr, "core: %s\n", last_error);
}
const char *core_error(void) { return last_error; }

// ---- hooks the decoder expects from the main program ------------------------------------

void modesQueueOutput(struct modesMessage *mm, struct aircraft *a) { (void)mm; (void)a; }
void receiverPositionChanged(float lat, float lon, float alt) { (void)lat; (void)lon; (void)alt; }
void sdrMonitor(void) {}

#ifndef CORE_NO_RTLSDR
static rtlsdr_dev_t *dev;
static int gains[64];
static int gain_steps;
static int current_gain;

static int cmp_int(const void *a, const void *b) { return *(const int *)a - *(const int *)b; }

int sdrGetGain(void) { return dev ? current_gain : -1; }
int sdrGetMaxGain(void) { return dev ? gain_steps - 1 : -1; }
double sdrGetGainDb(int step)
{
    if (!dev || gain_steps == 0) return 0.0;
    if (step < 0) step = 0;
    if (step >= gain_steps) step = gain_steps - 1;
    return gains[step] / 10.0;
}
int sdrSetGain(int step)
{
    if (!dev) return -1;
    if (step < 0) step = 0;
    if (step >= gain_steps) step = gain_steps - 1;
    if (rtlsdr_set_tuner_gain_mode(dev, 1) < 0 || rtlsdr_set_tuner_gain(dev, gains[step]) < 0)
        fprintf(stderr, "core: gain change failed\n");
    else
        current_gain = step;
    return current_gain;
}
#else
int sdrGetGain(void) { return -1; }
int sdrGetMaxGain(void) { return -1; }
double sdrGetGainDb(int step) { (void)step; return 0.0; }
int sdrSetGain(int step) { (void)step; return -1; }
#endif

// ---- decoder ----------------------------------------------------------------------------

static bool init_decoder(void)
{
    if (initialised) return true;
    memset(&Modes, 0, sizeof Modes);
    Modes.sample_rate = 2400000.0;
    Modes.freq = MODES_DEFAULT_FREQ;
    Modes.nfix_crc = 1;
    Modes.fix_df = 1;
    Modes.check_crc = 1;
    Modes.quiet = 1;
    Modes.maxRange = 1852 * 300;
    Modes.adaptive_min_gain_db = 0;
    Modes.adaptive_max_gain_db = 99999;
    Modes.adaptive_duty_cycle = 0.5;
    Modes.adaptive_burst_alpha = 2.0 / 6;
    Modes.adaptive_burst_change_delay = 5;
    Modes.adaptive_burst_loud_runlength = 10;
    Modes.adaptive_burst_loud_rate = 5.0;
    Modes.adaptive_burst_quiet_runlength = 10;
    Modes.adaptive_burst_quiet_rate = 5.0;
    Modes.adaptive_range_alpha = 2.0 / 6;
    Modes.adaptive_range_percentile = 40;
    Modes.adaptive_range_target = 30.0;
    Modes.adaptive_range_change_delay = 10;
    Modes.adaptive_range_scan_delay = 300;
    Modes.adaptive_range_rescan_delay = 3600;
    Modes.trailing_samples = (MODES_PREAMBLE_US + MODES_LONG_MSG_BITS + 16) * 1e-6 * Modes.sample_rate;

    if (!(Modes.log10lut = malloc(sizeof(uint16_t) * 65536))) return false;
    Modes.log10lut[0] = 0;
    for (int i = 1; i <= 65535; i++)
        Modes.log10lut[i] = (uint16_t)round(100.0 * log10(i));

    modesChecksumInit(Modes.nfix_crc);
    icaoFilterInit();
    modeACInit();
    if (!(converter = init_converter(INPUT_UC8, Modes.sample_rate, 0, &converter_state))) return false;
    initialised = true;
    return true;
}

static void *decoder_main(void *arg)
{
    (void)arg;
    setpriority(PRIO_PROCESS, 0, -8);
    while (!Modes.exit) {
        struct mag_buf *buf = fifo_dequeue(100);
        pthread_mutex_lock(&decoder_lock);
        if (buf) {
            virtual_now = buf->sysTimestamp;
            demodulate2400(buf);
            Modes.stats_current.samples_processed += buf->validLength - buf->overlap;
            Modes.stats_current.samples_dropped += buf->dropped;
        }
        if (!iq_file || file_realtime) {
            icaoFilterExpire();
            trackPeriodicUpdate();
        }
        pthread_mutex_unlock(&decoder_lock);
        if (buf) fifo_release(buf);
    }
    return NULL;
}

// Hand one block of 8-bit IQ to the decoder. With wait_ms == 0 the block is dropped if we are behind.
static void push_block(const unsigned char *iq, unsigned samples, uint32_t wait_ms, uint64_t start_time)
{
    if (!samples) return;
    struct mag_buf *out = fifo_acquire(wait_ms);
    if (!out) {
        dropped += samples;
        dropped_total += samples;
        sample_counter += samples;
        return;
    }
    if (samples > out->totalLength - out->overlap)
        samples = out->totalLength - out->overlap;
    out->flags = dropped ? MAGBUF_DISCONTINUOUS : 0;
    out->dropped = dropped;
    dropped = 0;
    out->sampleTimestamp = sample_counter * 12e6 / Modes.sample_rate;
    out->sysTimestamp = start_time;
    sample_counter += samples;
    converter((void *)iq, &out->data[out->overlap], samples, converter_state, &out->mean_level, &out->mean_power);
    out->validLength = out->overlap + samples;
    fifo_enqueue(out);
}

// ---- sources ----------------------------------------------------------------------------

#ifndef CORE_NO_RTLSDR
static void usb_callback(unsigned char *buf, uint32_t len, void *ctx)
{
    (void)ctx;
    if (Modes.exit) {
        rtlsdr_cancel_async(dev);
        return;
    }
    push_block(buf, len / 2, 0, mstime() - (uint64_t)(1e3 * (len / 2) / Modes.sample_rate));
}

static void *usb_main(void *arg)
{
    (void)arg;
    setpriority(PRIO_PROCESS, 0, -16);
    int r = rtlsdr_read_async(dev, usb_callback, NULL, 12, MODES_RTL_BUF_SIZE);
    if (!Modes.exit) {
        fprintf(stderr, "core: USB stream ended (%d), dongle lost\n", r);
        state = CORE_LOST;
    }
    return NULL;
}
#endif

static void *file_main(void *arg)
{
    (void)arg;
    unsigned char *buf = malloc(MODES_RTL_BUF_SIZE);
    uint64_t base = mstime();
    size_t n;
    while (buf && !Modes.exit && (n = fread(buf, 1, MODES_RTL_BUF_SIZE, iq_file)) > 1) {
        uint64_t t = base + (uint64_t)(sample_counter * 1e3 / Modes.sample_rate);
        if (file_realtime) {
            // Like a radio: a block is delivered once its last sample has been received, never before
            int64_t ahead = (int64_t)(t + (uint64_t)(n / 2 * 1e3 / Modes.sample_rate) + 1 - mstime());
            if (ahead > 0) usleep(ahead * 1000);
        }
        push_block(buf, n / 2, 10000, t);
    }
    free(buf);
    if (!Modes.exit) {
        fifo_drain();
        state = CORE_FILE_END;
    }
    return NULL;
}

// ---- control ----------------------------------------------------------------------------

static void stop_locked(void)
{
    if (threads_up) {
        Modes.exit = 1;
#ifndef CORE_NO_RTLSDR
        if (dev) rtlsdr_cancel_async(dev);
#endif
        fifo_halt();
        pthread_join(reader_tid, NULL);
        pthread_join(decoder_tid, NULL);
        threads_up = false;
        fifo_destroy();
    }
    pthread_mutex_lock(&decoder_lock);
#ifndef CORE_NO_RTLSDR
    if (dev) {
        rtlsdr_close(dev);
        dev = NULL;
    }
#endif
    if (iq_file) {
        fclose(iq_file);
        iq_file = NULL;
    }
    state = CORE_STOPPED;
    pthread_mutex_unlock(&decoder_lock);
}

static int launch(void *(*reader)(void *))
{
    if (!fifo_create(MODES_MAG_BUFFERS, MODES_MAG_BUF_SAMPLES + Modes.trailing_samples, Modes.trailing_samples)) {
        set_error("memoria insufficiente");
        return -10;
    }
    Modes.exit = 0;
    sample_counter = 0;
    dropped = 0;
    state = CORE_RUNNING;
    if (pthread_create(&decoder_tid, NULL, decoder_main, NULL)) {
        fifo_destroy();
        set_error("impossibile creare il thread di decodifica");
        return -11;
    }
    if (pthread_create(&reader_tid, NULL, reader, NULL)) {
        Modes.exit = 1;
        fifo_halt();
        pthread_join(decoder_tid, NULL);
        fifo_destroy();
        set_error("impossibile creare il thread di lettura");
        return -12;
    }
    threads_up = true;
    return 0;
}

int core_start_fd(int fd)
{
#ifdef CORE_NO_RTLSDR
    (void)fd;
    return -1;
#else
    int r = -1;
    pthread_mutex_lock(&control_lock);
    stop_locked();
    last_error[0] = 0;
    if (!init_decoder()) {
        set_error("memoria insufficiente");
        goto out;
    }
    rtlsdr_dev_t *d = NULL;
    if ((r = rtlsdr_open_fd(&d, fd)) < 0 || !d) {
        set_error("apertura della chiavetta fallita (%d)", r);
        r = -2;
        goto out;
    }
    if (rtlsdr_get_tuner_type(d) == RTLSDR_TUNER_UNKNOWN) {
        set_error("sintonizzatore non riconosciuto");
        rtlsdr_close(d);
        r = -3;
        goto out;
    }
    int n = rtlsdr_get_tuner_gains(d, NULL);
    if (n <= 0 || n > 64) {
        set_error("guadagni del sintonizzatore non leggibili");
        rtlsdr_close(d);
        r = -4;
        goto out;
    }
    rtlsdr_get_tuner_gains(d, gains);
    qsort(gains, n, sizeof gains[0], cmp_int);
    gain_steps = n;

    dev = d;
    sdrSetGain(n - 1);
    if (rtlsdr_set_sample_rate(d, (uint32_t)Modes.sample_rate) < 0 ||
        rtlsdr_set_center_freq(d, MODES_DEFAULT_FREQ) < 0 ||
        rtlsdr_reset_buffer(d) < 0) {
        set_error("la chiavetta non accetta 1090 MHz a 2,4 MS/s");
        stop_locked();
        r = -5;
        goto out;
    }
    Modes.adaptive_range_control = true;
    Modes.adaptive_burst_control = true;
    adaptive_init();
    r = launch(usb_main);
    if (r < 0) stop_locked();
out:
    pthread_mutex_unlock(&control_lock);
    return r;
#endif
}

int core_start_file(const char *path, bool realtime)
{
    int r = -1;
    pthread_mutex_lock(&control_lock);
    stop_locked();
    last_error[0] = 0;
    if (!init_decoder()) {
        set_error("memoria insufficiente");
        goto out;
    }
    if (!(iq_file = fopen(path, "rb"))) {
        set_error("non apro %s: %s", path, strerror(errno));
        goto out;
    }
    file_realtime = realtime;
    Modes.adaptive_range_control = Modes.adaptive_burst_control = false;
    r = launch(file_main);
    if (r < 0) stop_locked();
out:
    pthread_mutex_unlock(&control_lock);
    return r;
}

void core_stop(void)
{
    pthread_mutex_lock(&control_lock);
    stop_locked();
    pthread_mutex_unlock(&control_lock);
}

void core_set_position(double lat, double lon)
{
    pthread_mutex_lock(&decoder_lock);
    if (initialised || init_decoder()) {
        Modes.fUserLat = lat;
        Modes.fUserLon = lon;
        Modes.bUserFlags |= MODES_USER_LATLON_VALID;
    }
    pthread_mutex_unlock(&decoder_lock);
}

// ---- snapshot ---------------------------------------------------------------------------

struct strbuf { char *p; size_t len, cap; };

static void add(struct strbuf *b, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static void add(struct strbuf *b, const char *fmt, ...)
{
    for (;;) {
        va_list ap;
        va_start(ap, fmt);
        int n = vsnprintf(b->p + b->len, b->cap - b->len, fmt, ap);
        va_end(ap);
        if (n < 0) return;
        if ((size_t)n < b->cap - b->len) {
            b->len += n;
            return;
        }
        char *p = realloc(b->p, b->cap * 2 + n);
        if (!p) return;
        b->p = p;
        b->cap = b->cap * 2 + n;
    }
}

char *core_snapshot(void)
{
    struct strbuf b = { malloc(16384), 0, 16384 };
    if (!b.p) return NULL;
    b.p[0] = 0;

    pthread_mutex_lock(&decoder_lock);
    uint64_t now = (iq_file && !file_realtime) ? virtual_now : mstime();
    _messageNow = now;

    // Average noise floor since the previous snapshot
    static double last_sum;
    static uint64_t last_count;
    double noise = 0;
    struct stats *st = &Modes.stats_current;
    if (st->noise_power_count > last_count)
        noise = 10 * log10((st->noise_power_sum - last_sum) / (st->noise_power_count - last_count) + 1e-10);
    last_sum = st->noise_power_sum;
    last_count = st->noise_power_count;

    add(&b, "{\"state\":%d,\"now\":%llu,\"messages\":%u,\"samples\":%llu,\"dropped\":%llu,\"noise\":%.1f,\"gain\":%.1f,\"aircraft\":[",
        (int)state, (unsigned long long)now, st->messages_total, (unsigned long long)st->samples_processed,
        (unsigned long long)dropped_total, noise, sdrGetGainDb(sdrGetGain()));

    bool first = true;
    for (struct aircraft *a = Modes.aircrafts; a; a = a->next) {
        if (!a->reliable || (a->addr & MODES_NON_ICAO_ADDRESS)) continue;
        // The decoder keeps it for five minutes, but after 70 seconds nothing is known about it any more
        if (now > a->seen + 70000) continue;
        double sig = 0;
        for (int i = 0; i < 8; i++) sig += a->signalLevel[i];
        add(&b, "%s{\"hex\":\"%06X\",\"seen\":%.1f,\"messages\":%ld,\"rssi\":%.1f", first ? "" : ",",
            a->addr, now > a->seen ? (now - a->seen) / 1000.0 : 0.0, a->messages, 10 * log10(sig / 8 + 1e-5));
        first = false;
        if (a->category) add(&b, ",\"category\":\"%02X\"", a->category);
        if (trackDataValid(&a->callsign_valid)) {
            // The decoder only emits A-Z, 0-9, space and '?', but this string ends up in JSON: be strict.
            char cs[9];
            int n = 0;
            for (int i = 0; i < 8 && a->callsign[i]; i++)
                if (isalnum((unsigned char)a->callsign[i])) cs[n++] = a->callsign[i];
            cs[n] = 0;
            if (n) add(&b, ",\"callsign\":\"%s\"", cs);
        }
        if (trackDataValid(&a->position_valid))
            add(&b, ",\"lat\":%.6f,\"lon\":%.6f,\"posAge\":%.1f", a->lat, a->lon, trackDataAge(&a->position_valid) / 1000.0);
        if (trackDataValid(&a->altitude_baro_valid)) add(&b, ",\"alt\":%d", a->altitude_baro);
        else if (trackDataValid(&a->altitude_geom_valid)) add(&b, ",\"alt\":%d", a->altitude_geom);
        if (trackDataValid(&a->gs_valid)) add(&b, ",\"gs\":%.0f", a->gs);
        if (trackDataValid(&a->track_valid)) add(&b, ",\"track\":%.1f", a->track);
        else if (trackDataValid(&a->true_heading_valid)) add(&b, ",\"track\":%.1f", a->true_heading);
        else if (trackDataValid(&a->mag_heading_valid)) add(&b, ",\"track\":%.1f", a->mag_heading);
        if (trackDataValid(&a->baro_rate_valid)) add(&b, ",\"vrate\":%d", a->baro_rate);
        else if (trackDataValid(&a->geom_rate_valid)) add(&b, ",\"vrate\":%d", a->geom_rate);
        if (trackDataValid(&a->squawk_valid)) add(&b, ",\"squawk\":\"%04x\"", a->squawk);
        if (trackDataValid(&a->airground_valid) && a->airground == AG_GROUND) add(&b, ",\"ground\":true");
        add(&b, "}");
    }
    add(&b, "]}");
    pthread_mutex_unlock(&decoder_lock);
    return b.p;
}
