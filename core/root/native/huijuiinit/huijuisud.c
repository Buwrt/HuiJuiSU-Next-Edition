#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>

#ifndef HUI_SOCKET_NAME
#define HUI_SOCKET_NAME "huijui_ghost_socket"
#endif

#define REQUEST_TIMEOUT_MS 5000
#define RESPONSE_TIMEOUT_MS 5000
#define MAX_COMMAND_BYTES 4096
#define MAX_OUTPUT_BYTES (64 * 1024)
#define MAX_EXEC_TIMEOUT_MS 30000
#define IO_BATCHES 16
#define MAX_CLIENT_WORKERS 4

/* HUI/1 is a single-request, length-framed protocol. Only kernel-authenticated
 * UID 0 peers may use this existing-root execution channel. It does not grant
 * root to an application and must not be advertised as an authorization engine.
 *
 * Request: HUI/1 EXEC <timeout-ms> <command-bytes>\n<command>
 * Response: HUI/1 RESULT <exit> <timeout> <truncated> <error> <out-bytes> <err-bytes>\n<stdout><stderr>
 * error: 0 = none, 1 = bad request, 2 = request IO/deadline,
 *        3 = process setup, 4 = process IO/wait, 5 = disconnected client.
 * Exit is -1 when no exit status is available. Success requires exit 0 and all
 * three flags zero; shell output is never interpreted as a success marker.
 */
enum result_error { RESULT_OK, BAD_REQUEST, REQUEST_IO, PROCESS_SETUP, PROCESS_IO, CLIENT_GONE };
struct capture { char bytes[MAX_OUTPUT_BYTES]; size_t used; int closed; };
struct result {
    struct capture out, err;
    int exit_code, timed_out, truncated, error;
};

static long long monotonic_ms(void)
{
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) != 0) return -1;
    return (long long)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

static int remaining_ms(long long deadline)
{
    long long now = monotonic_ms(), remaining;
    if (now < 0) return 0;
    remaining = deadline - now;
    return remaining > 0 ? (int)remaining : 0;
}

static int wait_ready(int fd, short events, long long deadline)
{
    struct pollfd p = { .fd = fd, .events = events };
    for (;;) {
        int left = remaining_ms(deadline), ready;
        if (left <= 0) return 0;
        ready = poll(&p, 1, left);
        if (ready < 0 && errno == EINTR) continue;
        return ready > 0 && (p.revents & (events | POLLHUP)) != 0;
    }
}

static int read_exact(int fd, char *buf, size_t count, long long deadline)
{
    size_t used = 0;
    while (used < count) {
        ssize_t got;
        if (!wait_ready(fd, POLLIN, deadline)) return 0;
        got = recv(fd, buf + used, count - used, MSG_DONTWAIT);
        if (got < 0 && (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)) continue;
        if (got <= 0) return 0;
        used += (size_t)got;
    }
    return 1;
}

static int write_all(int fd, const char *buf, size_t count, long long deadline)
{
    size_t used = 0;
    while (used < count) {
        ssize_t sent;
        if (!wait_ready(fd, POLLOUT, deadline)) return 0;
        sent = send(fd, buf + used, count - used, MSG_DONTWAIT | MSG_NOSIGNAL);
        if (sent < 0 && (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)) continue;
        if (sent <= 0) return 0;
        used += (size_t)sent;
    }
    return 1;
}

#ifndef HUI_DAEMON_TEST
static int is_root_peer(int fd)
{
    struct ucred cred;
    socklen_t len = sizeof(cred);
    return getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &len) == 0 &&
           len == sizeof(cred) && cred.uid == 0;
}
#endif

static void send_result(int fd, const struct result *result)
{
    char header[128];
    long long deadline = monotonic_ms() + RESPONSE_TIMEOUT_MS;
    int length = snprintf(header, sizeof(header), "HUI/1 RESULT %d %d %d %d %zu %zu\n",
            result->exit_code, result->timed_out, result->truncated, result->error,
            result->out.used, result->err.used);
    if (length <= 0 || (size_t)length >= sizeof(header)) return;
    if (!write_all(fd, header, (size_t)length, deadline)) return;
    if (!write_all(fd, result->out.bytes, result->out.used, deadline)) return;
    write_all(fd, result->err.bytes, result->err.used, deadline);
}

static int require_request_eof(int fd, long long deadline)
{
    char extra;
    for (;;) {
        ssize_t got;
        if (!wait_ready(fd, POLLIN, deadline)) return 0;
        got = recv(fd, &extra, 1, MSG_DONTWAIT);
        if (got == 0) return 1;
        if (got > 0) return -1;
        if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
        return 0;
    }
}

static int read_request(int fd, char *command, unsigned *timeout_ms, struct result *result)
{
    char header[96], canonical[96];
    unsigned command_bytes = 0;
    int length = 0, parsed = 0;
    long long deadline = monotonic_ms() + REQUEST_TIMEOUT_MS;
    while (length < (int)sizeof(header) - 1) {
        char next;
        if (!read_exact(fd, &next, 1, deadline)) { result->error = REQUEST_IO; return 0; }
        if (next == '\n') break;
        if (next == '\0' || next == '\r') { result->error = BAD_REQUEST; return 0; }
        header[length++] = next;
    }
    header[length] = '\0';
    if (length == (int)sizeof(header) - 1 ||
        sscanf(header, "HUI/1 EXEC %u %u%n", timeout_ms, &command_bytes, &parsed) != 2 ||
        parsed != length || *timeout_ms == 0 || *timeout_ms > MAX_EXEC_TIMEOUT_MS ||
        command_bytes == 0 || command_bytes > MAX_COMMAND_BYTES) {
        result->error = BAD_REQUEST; return 0;
    }
    /* Reject signed/overflowed/noncanonical integers instead of silently coercing them. */
    snprintf(canonical, sizeof(canonical), "HUI/1 EXEC %u %u", *timeout_ms, command_bytes);
    if (strcmp(canonical, header) != 0) { result->error = BAD_REQUEST; return 0; }
    if (!read_exact(fd, command, command_bytes, deadline)) { result->error = REQUEST_IO; return 0; }
    if (memchr(command, '\0', command_bytes)) { result->error = BAD_REQUEST; return 0; }
    command[command_bytes] = '\0';
    int eof = require_request_eof(fd, deadline);
    if (eof != 1) { result->error = eof < 0 ? BAD_REQUEST : REQUEST_IO; return 0; }
    return 1;
}

static void drain_pipe(int fd, struct capture *capture, struct result *result)
{
    char buffer[4096];
    for (int batch = 0; batch < IO_BATCHES && !capture->closed; ++batch) {
        ssize_t got = read(fd, buffer, sizeof(buffer));
        if (got > 0) {
            size_t room = sizeof(capture->bytes) - capture->used;
            size_t keep = (size_t)got < room ? (size_t)got : room;
            if (keep) memcpy(capture->bytes + capture->used, buffer, keep);
            capture->used += keep;
            if ((size_t)got > keep) result->truncated = 1;
        } else if (got == 0) capture->closed = 1;
        else if (errno == EINTR) continue;
        else if (errno != EAGAIN && errno != EWOULDBLOCK) {
            result->error = PROCESS_IO;
            capture->closed = 1;
        } else break;
    }
}

static void kill_command(pid_t child)
{
    /* Parent and child both establish the group before exec. Ordinary descendants
     * are terminated together; this trusted-root API is not a process sandbox. */
    kill(-child, SIGKILL);
    kill(child, SIGKILL);
}

static void execute_command(int client, const char *command, unsigned timeout_ms, struct result *result)
{
    int out_pipe[2] = {-1, -1}, err_pipe[2] = {-1, -1};
    int status = 0, reaped = 0;
    pid_t child;
    long long deadline;
    if (pipe2(out_pipe, O_CLOEXEC) != 0 || pipe2(err_pipe, O_CLOEXEC) != 0) {
        result->error = PROCESS_SETUP;
        if (out_pipe[0] >= 0) { close(out_pipe[0]); close(out_pipe[1]); }
        return;
    }
    deadline = monotonic_ms() + timeout_ms;
    child = fork();
    if (child == 0) {
        int input;
        signal(SIGPIPE, SIG_DFL);
        if (setpgid(0, 0) != 0) _exit(126);
        input = open("/dev/null", O_RDONLY);
        if (input < 0 || dup2(input, STDIN_FILENO) < 0 ||
            dup2(out_pipe[1], STDOUT_FILENO) < 0 || dup2(err_pipe[1], STDERR_FILENO) < 0) _exit(126);
        close(input);
        close(out_pipe[0]); close(out_pipe[1]); close(err_pipe[0]); close(err_pipe[1]);
#ifdef __ANDROID__
        execl("/system/bin/sh", "sh", "-c", command, (char *)NULL);
#else
        execl("/bin/sh", "sh", "-c", command, (char *)NULL);
#endif
        _exit(127);
    }
    close(out_pipe[1]); close(err_pipe[1]);
    if (child < 0) { result->error = PROCESS_SETUP; goto close_pipes; }
    setpgid(child, child);
    if (fcntl(out_pipe[0], F_SETFL, O_NONBLOCK) < 0 ||
        fcntl(err_pipe[0], F_SETFL, O_NONBLOCK) < 0) {
        result->error = PROCESS_SETUP;
    } else for (;;) {
        struct pollfd fds[3] = {
            { .fd = result->out.closed ? -1 : out_pipe[0], .events = POLLIN },
            { .fd = result->err.closed ? -1 : err_pipe[0], .events = POLLIN },
            { .fd = client, .events = 0 }
        };
        int ready;
        pid_t waited;
        if (!reaped) {
            waited = waitpid(child, &status, WNOHANG);
            if (waited == child) reaped = 1;
            else if (waited < 0 && errno != EINTR) { result->error = PROCESS_IO; break; }
        }
        if (reaped && result->out.closed && result->err.closed) break;
        if (remaining_ms(deadline) == 0) { result->timed_out = 1; break; }
        /* A short bounded poll also observes process exit when no pipe is open. */
        int left = remaining_ms(deadline);
        ready = poll(fds, 3, left < 25 ? left : 25);
        if (ready < 0 && errno == EINTR) continue;
        if (ready < 0) { result->error = PROCESS_IO; break; }
        if (fds[2].revents & (POLLERR | POLLHUP | POLLNVAL)) { result->error = CLIENT_GONE; break; }
        if (fds[0].revents) drain_pipe(out_pipe[0], &result->out, result);
        if (fds[1].revents) drain_pipe(err_pipe[0], &result->err, result);
        if (result->error) break;
    }
    if (!reaped || result->timed_out || result->error) {
        long long reap_deadline = monotonic_ms() + 250;
        kill_command(child);
        /* Never block the single accept loop in waitpid, including uninterruptible
         * children. Any late zombie is reaped before the next accepted request. */
        while (!reaped && remaining_ms(reap_deadline) > 0) {
            pid_t waited = waitpid(child, &status, WNOHANG);
            if (waited == child) reaped = 1;
            else if (waited < 0 && errno != EINTR) break;
            else poll(NULL, 0, 5);
        }
    }
    if (reaped) {
        if (WIFEXITED(status)) result->exit_code = WEXITSTATUS(status);
        else if (WIFSIGNALED(status)) result->exit_code = 128 + WTERMSIG(status);
    }
close_pipes:
    close(out_pipe[0]); close(err_pipe[0]);
}

static void handle_client(int client)
{
    char command[MAX_COMMAND_BYTES + 1];
    unsigned timeout_ms = 0;
    struct result result = { .exit_code = -1 };
    if (read_request(client, command, &timeout_ms, &result))
        execute_command(client, command, timeout_ms, &result);
    send_result(client, &result);
}

int main(void)
{
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    size_t name_bytes = strlen(HUI_SOCKET_NAME);
    int server;
    unsigned workers = 0;
#ifndef HUI_DAEMON_TEST
    if (geteuid() != 0) return 1;
#endif
    if (name_bytes + 1 > sizeof(addr.sun_path)) return 1;
    signal(SIGPIPE, SIG_IGN);
    signal(SIGCHLD, SIG_DFL);
    prctl(PR_SET_NAME, "huijuisud", 0, 0, 0);
    prctl(PR_SET_DUMPABLE, 0, 0, 0);
    server = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (server < 0) return 1;
    memcpy(addr.sun_path + 1, HUI_SOCKET_NAME, name_bytes);
    if (bind(server, (struct sockaddr *)&addr,
             (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + name_bytes)) != 0 ||
        listen(server, 5) != 0) { close(server); return 1; }
    for (;;) {
        int client;
        while (waitpid(-1, NULL, WNOHANG) > 0) if (workers > 0) workers--;
        if (workers >= MAX_CLIENT_WORKERS) {
            int status;
            pid_t finished;
            do { finished = waitpid(-1, &status, 0); } while (finished < 0 && errno == EINTR);
            if (finished > 0 && workers > 0) workers--;
            continue;
        }
        client = accept4(server, NULL, NULL, SOCK_CLOEXEC);
        if (client < 0) {
            if (errno != EINTR && errno != ECONNABORTED) usleep(50 * 1000);
            continue;
        }
        {
            pid_t worker = fork();
            if (worker == 0) {
                close(server);
#ifdef HUI_DAEMON_TEST
                handle_client(client);
#else
                if (is_root_peer(client)) handle_client(client);
#endif
                close(client);
                _exit(0);
            }
            if (worker > 0) workers++;
            close(client);
        }
    }
}
