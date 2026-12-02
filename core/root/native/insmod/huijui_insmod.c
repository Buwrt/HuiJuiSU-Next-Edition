/* SPDX-License-Identifier: GPL-2.0-only
 * Load the original module through the kernel's standard verification path.
 * Never rewrite vermagic, symbol CRCs, signatures or module bytes.
 */
#define _GNU_SOURCE
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

int main(int argc, char **argv)
{
    struct stat st;
    int fd, error;
    long result;
    unsigned char header[20];
    ssize_t got;

    if (argc != 2 || !argv[1][0]) {
        fprintf(stderr, "Usage: huijui_insmod <module.ko>\n");
        return 2;
    }
    fd = open(argv[1], O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    if (fd < 0) {
        fprintf(stderr, "huijui_insmod: open: %s (errno=%d)\n", strerror(errno), errno);
        return 3;
    }
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 64) {
        fprintf(stderr, "huijui_insmod: expected a regular ELF module file\n");
        close(fd);
        return 4;
    }
    do {
        got = pread(fd, header, sizeof(header), 0);
    } while (got < 0 && errno == EINTR);
    if (got != (ssize_t)sizeof(header) || memcmp(header, ELFMAG, SELFMAG) ||
        header[EI_CLASS] != ELFCLASS64 || header[EI_DATA] != ELFDATA2LSB ||
        header[16] != ET_REL || header[17] != 0 ||
        header[18] != (EM_AARCH64 & 0xff) || header[19] != (EM_AARCH64 >> 8)) {
        fprintf(stderr, "huijui_insmod: expected an ELF64 little-endian AArch64 ET_REL module\n");
        close(fd);
        return 4;
    }
#ifdef SYS_finit_module
    result = syscall(SYS_finit_module, fd, "", 0);
    error = errno;
#else
    result = -1;
    error = ENOSYS;
#endif
    close(fd);
    if (result) {
        fprintf(stderr, "huijui_insmod: finit_module: %s (errno=%d); check target ABI, exported symbol CRCs, signing policy and kernel logs\n", strerror(error), error);
        return 5;
    }
    puts("huijui_insmod: module accepted by kernel");
    return 0;
}
