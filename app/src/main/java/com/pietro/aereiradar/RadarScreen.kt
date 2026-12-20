package com.pietro.aereiradar

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

private val Panel = Color(0xF2121A23)
private val Line = Color(0xFF26323E)
private val Ink = Color(0xFFE9EEF3)
private val Dim = Color(0xFF93A1AF)
private val Good = Color(0xFF3DDC84)
private val Warn = Color(0xFFFFC53D)
private val Bad = Color(0xFFFF5A5F)
private val Shape = RoundedCornerShape(16.dp)
private val Numbers = TextStyle(fontFeatureSettings = "tnum")

private val integers = NumberFormat.getIntegerInstance(Locale.ITALY)
fun number(n: Int): String = integers.format(n)
fun feet(ft: Int): String = number(ft) + " ft"

private fun bandColor(band: Int) = Color(AltitudeScale.argb(band))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarScreen(receiver: Receiver, me: Position?, start: Position?) {
    val state by receiver.state.collectAsStateWithLifecycle()
    val controller = remember { MapController() }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showList by rememberSaveable { mutableStateOf(false) }
    var centred by rememberSaveable { mutableStateOf(start != null) }
    val aircraft = state.aircraft.firstOrNull { it.hex == selected }

    LaunchedEffect(me) {
        if (!centred && me != null) {
            centred = true
            controller.flyTo(me.lat, me.lon, 7.5)
        }
    }
    BackHandler(selected != null) { selected = null }

    MaterialTheme(colorScheme = darkColorScheme(primary = Good, surface = Panel, onSurface = Ink)) {
        CompositionLocalProvider(LocalContentColor provides Ink) {
            var bottomHeight by remember { mutableStateOf(0.dp) }
            val density = LocalDensity.current
            Box(Modifier.fillMaxSize()) {
                RadarMap(controller, state, me, start, selected, { selected = it }, bottomHeight)

                StatusBar(state, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp))

                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .onSizeChanged { bottomHeight = with(density) { it.height.toDp() } }
                        .navigationBarsPadding().padding(12.dp).widthIn(max = 560.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (me != null) {
                        Text(
                            "La mia posizione",
                            Modifier.align(Alignment.End).clip(CircleShape).background(Panel)
                                .clickable { controller.flyTo(me.lat, me.lon, 7.5) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                    when {
                        state.status != Status.LISTENING && state.aircraft.isEmpty() -> Setup(state, receiver::retry)
                        aircraft != null -> Details(aircraft, me) { selected = null }
                        else -> Summary(state) { showList = true }
                    }
                }
            }

            if (showList) {
                ModalBottomSheet({ showList = false }, containerColor = Color(0xFF121A23), contentColor = Ink) {
                    AircraftList(state.aircraft, me) { a ->
                        selected = a.hex
                        showList = false
                        if (a.lat != null && a.lon != null) controller.flyTo(a.lat, a.lon, 8.0)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBar(state: RadarState, modifier: Modifier) {
    val (color, text) = when (state.status) {
        Status.NO_DONGLE -> Dim to "Chiavetta non collegata"
        Status.NEEDS_PERMISSION -> Warn to "Serve il permesso USB"
        Status.STARTING -> Warn to "Avvio della chiavetta…"
        Status.ERROR -> Bad to "Chiavetta in errore"
        Status.LISTENING -> when {
            state.lossy -> Warn to "In ascolto, ma perdo campioni"
            state.messageRate == 0 -> Warn to "In ascolto, nessun segnale"
            else -> Good to "In ascolto su 1090 MHz"
        }
    }
    Row(
        modifier.clip(CircleShape).background(Panel).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(9.dp))
        Text(if (state.demo) "PROVA: registrazione, non dal vivo" else text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (state.status == Status.LISTENING) {
            Spacer(Modifier.width(12.dp))
            Text("${state.messageRate} msg/s", color = Dim, fontSize = 13.sp, style = Numbers)
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(Shape).background(Panel).animateContentSize().padding(16.dp), content = content)

@Composable
private fun Setup(state: RadarState, retry: () -> Unit) = Card {
    val (title, body) = when (state.status) {
        Status.NEEDS_PERMISSION -> "Dai il permesso alla chiavetta" to
            "Android chiede conferma prima di farmi usare la RTL-SDR. Spunta anche «Apri sempre», così la prossima volta parte da sola."
        Status.STARTING -> "Un momento" to "Sto sintonizzando la chiavetta su 1090 MHz."
        Status.ERROR -> "Non riesco a usare la chiavetta" to
            "${state.error ?: "Errore sconosciuto"}. Staccala, riattaccala e riprova."
        else -> "Collega la RTL-SDR V4" to
            "Attaccala alla porta USB-C con un adattatore OTG e monta l'antenna. Gli aerei compaiono da soli."
    }
    Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(body, color = Dim, fontSize = 15.sp, lineHeight = 21.sp)
    if (state.status == Status.ERROR || state.status == Status.NEEDS_PERMISSION) {
        Spacer(Modifier.height(12.dp))
        Button(retry, colors = ButtonDefaults.buttonColors(contentColor = Color(0xFF06210F))) {
            Text(if (state.status == Status.ERROR) "Riprova" else "Chiedi il permesso")
        }
    }
}

@Composable
private fun Summary(state: RadarState, openList: () -> Unit) = Card(Modifier.clickable(onClick = openList)) {
    val placed = state.aircraft.count { it.hasPosition }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when (state.aircraft.size) { 0 -> "Nessun aereo, per ora"; 1 -> "1 aereo ricevuto"; else -> "${state.aircraft.size} aerei ricevuti" },
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    state.status != Status.LISTENING -> "Ultimi dati ricevuti, la chiavetta non sta ascoltando"
                    state.aircraft.isEmpty() -> "Metti l'antenna in verticale, vicino a una finestra o all'aperto"
                    else -> "$placed sulla mappa" + if (state.gain > 0) " · guadagno ${String.format(Locale.ITALY, "%.1f", state.gain)} dB" else ""
                },
                color = Dim, fontSize = 14.sp, style = Numbers,
            )
        }
        if (state.aircraft.isNotEmpty()) Text("Elenco", color = Good, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(14.dp))
    AltitudeLegend()
}

@Composable
private fun AltitudeLegend() {
    Canvas(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)) {
        val w = size.width / AltitudeScale.BANDS
        repeat(AltitudeScale.BANDS) { drawRect(bandColor(it), Offset(it * w, 0f), Size(w + 1, size.height)) }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (t in listOf("0", "10.000", "20.000", "30.000", "40.000 ft")) Text(t, color = Dim, fontSize = 11.sp, style = Numbers)
    }
}

@Composable
private fun Details(a: Aircraft, me: Position?, close: () -> Unit) = Card {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 5.dp, height = 38.dp).clip(CircleShape).background(bandColor(AltitudeScale.band(a))))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "ICAO ${a.hex}" + (a.squawk?.let { " · squawk $it" } ?: "") + " · visto ${a.seen.roundToInt()} s fa",
                color = Dim, fontSize = 13.sp, style = Numbers,
            )
        }
        TextButton(close) { Text("Chiudi") }
    }
    a.emergency?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, Modifier.clip(RoundedCornerShape(8.dp)).background(Bad).padding(horizontal = 10.dp, vertical = 5.dp), color = Color(0xFF2A0507), fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(14.dp))
    Row {
        Value("Quota", if (a.onGround) "A terra" else a.altitudeFt?.let(::feet), if (a.onGround) null else a.altitudeFt?.let { ft -> number((ft * 0.3048).roundToInt()) + " m" }, Modifier.weight(1f))
        Value("Velocità", a.speedKt?.let { "$it kt" }, a.speedKt?.let { kt -> "${(kt * 1.852).roundToInt()} km/h" }, Modifier.weight(1f))
    }
    Spacer(Modifier.height(12.dp))
    Row {
        val v = a.verticalRate
        Value(
            "Variazione di quota",
            v?.let { (if (it > 0) "+" else "") + number(it) + " ft/min" },
            v?.let { if (it > 250) "in salita" else if (it < -250) "in discesa" else "livellato" },
            Modifier.weight(1f),
        )
        val d = a.distanceKm(me)
        if (d != null) Value("Distanza da te", "${d.roundToInt()} km", a.track?.let { "rotta ${it.roundToInt()}°" }, Modifier.weight(1f))
        else Value("Rotta", a.track?.let { "${it.roundToInt()}°" }, null, Modifier.weight(1f))
    }
    if (!a.hasPosition) {
        Spacer(Modifier.height(12.dp))
        Text("Non trasmette la posizione, quindi non può comparire sulla mappa.", color = Dim, fontSize = 13.sp)
    }
}

@Composable
private fun Value(label: String, value: String?, extra: String?, modifier: Modifier) = Column(modifier) {
    Text(label, color = Dim, fontSize = 13.sp)
    Text(value ?: "non trasmessa", fontSize = if (value == null) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold, color = if (value == null) Dim else Ink, style = Numbers)
    if (extra != null) Text(extra, color = Dim, fontSize = 13.sp, style = Numbers)
}

@Composable
private fun AircraftList(aircraft: List<Aircraft>, me: Position?, pick: (Aircraft) -> Unit) {
    val sorted = aircraft.sortedWith(
        compareBy<Aircraft>({ !it.hasPosition }, { it.distanceKm(me) ?: Double.MAX_VALUE }).thenBy { it.name }
    )
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        items(sorted, key = { it.hex }) { a ->
            Row(
                Modifier.fillMaxWidth().clickable { pick(a) }.padding(horizontal = 20.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 5.dp, height = 34.dp).clip(CircleShape).background(bandColor(AltitudeScale.band(a))))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        a.emergency ?: if (!a.hasPosition) "senza posizione" else a.distanceKm(me)?.let { "a ${it.roundToInt()} km da te" } ?: "ICAO ${a.hex}",
                        color = if (a.emergency != null) Bad else Dim, fontSize = 13.sp, style = Numbers,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(if (a.onGround) "A terra" else a.altitudeFt?.let(::feet) ?: "quota ignota", fontSize = 15.sp, style = Numbers)
                    a.speedKt?.let { Text("$it kt", color = Dim, fontSize = 13.sp, style = Numbers) }
                }
            }
            HorizontalDivider(Modifier.padding(start = 37.dp), color = Line)
        }
    }
}
