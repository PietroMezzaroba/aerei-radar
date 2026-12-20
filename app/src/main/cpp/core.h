// AereiRadar receiver core: RTL-SDR (or IQ file) -> dump1090-fa decoder -> JSON snapshot.
#ifndef AEREI_CORE_H
#define AEREI_CORE_H
#include <stdbool.h>

enum { CORE_STOPPED = 0, CORE_RUNNING = 1, CORE_LOST = 2, CORE_FILE_END = 3 };

// All return 0 on success, a negative number on failure (see core_error()).
int core_start_fd(int fd);
int core_start_file(const char *path, bool realtime);
void core_stop(void);
void core_set_position(double lat, double lon);
const char *core_error(void);
// Caller frees. Never NULL unless out of memory.
char *core_snapshot(void);
#endif
