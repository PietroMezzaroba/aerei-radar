// realtime <file.uc8> <expected>: plays a recording in real time and checks that, once seen, no aircraft disappears.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "core.h"
int main(int argc, char **argv)
{
    if (argc < 3 || core_start_file(argv[1], true) < 0) return 2;
    int want = atoi(argv[2]), reached = 0, lost = 0, polls = 0, end = 0;
    while (!end) {
        char *s = core_snapshot();
        int n = 0;
        for (char *p = s; (p = strstr(p, "\"hex\"")); p++) n++;
        if (n >= want) reached = 1;
        else if (reached) lost++;
        end = strstr(s, "\"state\":3") != NULL;
        free(s);
        polls++;
        usleep(100000);
    }
    core_stop();
    printf("%s: reached %d aircraft: %s, snapshots with a missing aircraft: %d of %d\n",
           reached && !lost ? "PASS" : "FAIL", want, reached ? "yes" : "no", lost, polls);
    return !(reached && !lost);
}
