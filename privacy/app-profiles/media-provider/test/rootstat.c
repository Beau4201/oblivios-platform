// SPDX-License-Identifier: Apache-2.0
// rootstat PATH...: what the calling uid learns of each path. "cached" asks the kernel's cache alone, "forced" always
// asks the file system. Built static by root-twin.sh and run on the device.
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

static void show(const char *path, const char *how, int flags) {
    struct statx s;
    if (statx(AT_FDCWD, path, flags, STATX_BASIC_STATS, &s)) {
        printf("%s %s %s\n", path, how, strerror(errno));
        return;
    }
    printf("%s %s given nlink=%u mtime=%lld\n", path, how, s.stx_nlink, (long long)s.stx_mtime.tv_sec);
}

int main(int argc, char **argv) {
    for (int i = 1; i < argc; i++) {
        show(argv[i], "cached", AT_STATX_DONT_SYNC);
        show(argv[i], "stat", 0);
        show(argv[i], "forced", AT_STATX_FORCE_SYNC);
        DIR *dir = opendir(argv[i]);
        printf("%s opendir %s\n", argv[i], dir ? "given" : strerror(errno));
        if (dir) closedir(dir);
    }
    return 0;
}
