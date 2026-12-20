// decode_iq <file.uc8>: run an IQ recording (2.4 MS/s, unsigned 8 bit) through the app's receiver core.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "core.h"
int main(int argc, char **argv)
{
    if (argc < 2) return 2;
    for (int pass = 0; pass < (argc > 2 ? atoi(argv[2]) : 1); pass++) {
        if (core_start_file(argv[1], false) < 0) { fprintf(stderr, "%s\n", core_error()); return 1; }
        char *s;
        while ((s = core_snapshot()) && !strstr(s, "\"state\":3")) { free(s); usleep(20000); }
        usleep(200000); // last block may still be decoding
        free(s);
        s = core_snapshot();
        puts(s);
        free(s);
        core_stop();
    }
    return 0;
}
