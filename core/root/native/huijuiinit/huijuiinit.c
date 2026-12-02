/* SPDX-License-Identifier: GPL-2.0-only
 * Optional early-init wrapper for offline image preparation.
 * ksud boot-patch -i <this binary> -m <module> packages /kernelsu.ko and
 * preserves the stock /init as /init.real. Keep a failed module optional.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define TAG "[huijuiinit] "
#define INSMOD_TIMEOUT_MS 4000

static void load_optional_module(void)
{
    const char *paths[] = {"/kernelsu.ko", "/hui_all.ko", "/huijui_phantom.ko", NULL};
    int i;
    for (i = 0; paths[i]; ++i) {
        struct stat st;
        int fd = open(paths[i], O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
        int error;
        long result;
        if (fd < 0) {
            if (errno == ENOENT)
                continue;
            fprintf(stderr, TAG "open %s: %s\n", paths[i], strerror(errno));
            _exit(2);
        }
        if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size < 64) {
            close(fd);
            fprintf(stderr, TAG "invalid module file: %s\n", paths[i]);
            _exit(2);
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
            fprintf(stderr, TAG "module rejected: %s (errno=%d); continuing stock init\n", strerror(error), error);
            _exit(3);
        }
        fprintf(stderr, TAG "HUI module accepted; root provider remains separate\n");
        _exit(0);
    }
    fprintf(stderr, TAG "no packaged module; continuing stock init\n");
    _exit(2);
}

static long elapsed_ms(const struct timespec *start)
{
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now))
        return INSMOD_TIMEOUT_MS;
    return (now.tv_sec - start->tv_sec) * 1000L + (now.tv_nsec - start->tv_nsec) / 1000000L;
}

static void wait_optional_module(pid_t pid)
{
    struct timespec start;
    const struct timespec delay = {.tv_sec = 0, .tv_nsec = 20000000};
    int status;
    if (clock_gettime(CLOCK_MONOTONIC, &start)) {
        kill(pid, SIGKILL);
        return;
    }
    while (elapsed_ms(&start) < INSMOD_TIMEOUT_MS) {
        pid_t result = waitpid(pid, &status, WNOHANG);
        if (result == pid) {
            if (!WIFEXITED(status) || WEXITSTATUS(status))
                fprintf(stderr, TAG "module initialization failed; continuing stock init\n");
            return;
        }
        if (result < 0 && errno != EINTR)
            return;
        nanosleep(&delay, NULL);
    }
    kill(pid, SIGKILL);
    /* A kernel module init may be uninterruptible. Never block PID 1 waiting
     * for SIGKILL delivery; stock init inherits/reaps any surviving child. */
    waitpid(pid, &status, WNOHANG);
    fprintf(stderr, TAG "module initialization timeout; continuing stock init\n");
}

int main(int argc, char **argv, char **envp)
{
    const char *real_init[] = {"/init.real", "/system/bin/init", NULL};
    pid_t child;
    int i;
    (void)argc;
    fprintf(stderr, TAG "HUI_BOOT_INIT_PROTOCOL=1\n");
    if (getpid() != 1) {
        fprintf(stderr, TAG "early-init wrapper must run as PID 1\n");
        return 2;
    }
    child = fork();
    if (child == 0)
        load_optional_module();
    if (child > 0)
        wait_optional_module(child);
    else if (child < 0)
        fprintf(stderr, TAG "fork: %s; continuing stock init\n", strerror(errno));

    for (i = 0; real_init[i]; ++i) {
        execve(real_init[i], argv, envp);
        fprintf(stderr, TAG "exec %s: %s\n", real_init[i], strerror(errno));
    }
    /* Cannot manufacture a working stock init if the image lacked one. */
    fprintf(stderr, TAG "fatal: original init is unavailable\n");
    return 1;
}
