/* SPDX-License-Identifier: GPL-2.0-only
 * HUI's development client. No external su, daemon, or inherited root fallback.
 */
#define _GNU_SOURCE
#include "hui_root_client.h"
#include <errno.h>
#include <inttypes.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int fail(const char *operation, int error)
{
    fprintf(stderr, "HUI_ROOT_ERROR operation=%s errno=%d detail=%s\n",
            operation, error < 0 ? -error : error, hui_root_error_detail(error));
    return 125;
}

static int decimal(const char *text, uint64_t max, uint64_t *value)
{
    uint64_t parsed = 0;
    if (!text || !*text) return 0;
    for (const unsigned char *p = (const unsigned char *)text; *p; ++p) {
        unsigned int digit = *p - '0';
        if (digit > 9 || digit > max || parsed > (max - digit) / 10) return 0;
        parsed = parsed * 10 + digit;
    }
    *value = parsed;
    return 1;
}

static int hex_digit(unsigned char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static int signer_hex(const char *text, unsigned char signer[HUI_ROOT_SIGNER_BYTES])
{
    if (!text || strlen(text) != HUI_ROOT_SIGNER_BYTES * 2) return 0;
    unsigned int nonzero = 0;
    for (unsigned int i = 0; i < HUI_ROOT_SIGNER_BYTES; ++i) {
        int hi = hex_digit(text[2*i]), lo = hex_digit(text[2*i+1]);
        if (hi < 0 || lo < 0) return 0;
        signer[i] = (hi << 4) | lo; nonzero |= signer[i];
    }
    return nonzero != 0;
}

static void usage(FILE *out)
{
    fputs("HUI Root development helper (ABI 2)\n"
          "  hui_su --info\n"
          "  hui_su --bootstrap UID EPOCH SIGNER_SHA256_HEX\n"
          "  hui_su --get-policy UID EPOCH\n"
          "  hui_su --set-policy UID 0|1 EPOCH\n"
          "  hui_su --exec EPOCH -- COMMAND [ARG...]\n"
          "Bootstrap requires trusted uid0 code that has independently verified the APK signer.\n"
          "A signer digest supplied here is metadata, not proof of signer verification.\n"
          "Grants require explicit policy and an isolated helper; Android confinement is unsupported.\n", out);
}

int main(int argc, char **argv)
{
    uint64_t uid = 0, epoch = 0, allowed = 0;
    unsigned char signer[HUI_ROOT_SIGNER_BYTES];
    enum { INFO, BOOTSTRAP, GET, SET, EXEC } operation;
    if (argc == 2 && strcmp(argv[1], "--help") == 0) { usage(stdout); return 0; }
    if (argc == 2 && strcmp(argv[1], "--info") == 0) operation = INFO;
    else if (argc == 5 && strcmp(argv[1], "--bootstrap") == 0 &&
             decimal(argv[2], HUI_ROOT_UID_MAX, &uid) && uid >= HUI_ROOT_UID_MIN &&
             decimal(argv[3], UINT64_MAX, &epoch) && epoch && signer_hex(argv[4], signer)) operation = BOOTSTRAP;
    else if (argc == 4 && strcmp(argv[1], "--get-policy") == 0 &&
             decimal(argv[2], HUI_ROOT_UID_MAX, &uid) && uid >= HUI_ROOT_UID_MIN &&
             decimal(argv[3], UINT64_MAX, &epoch) && epoch) operation = GET;
    else if (argc == 5 && strcmp(argv[1], "--set-policy") == 0 &&
             decimal(argv[2], HUI_ROOT_UID_MAX, &uid) && uid >= HUI_ROOT_UID_MIN &&
             decimal(argv[3], 1, &allowed) &&
             decimal(argv[4], UINT64_MAX, &epoch) && epoch) operation = SET;
    else if (argc >= 5 && strcmp(argv[1], "--exec") == 0 &&
             decimal(argv[2], UINT64_MAX, &epoch) && epoch &&
             strcmp(argv[3], "--") == 0 && *argv[4]) operation = EXEC;
    else { usage(stderr); return 64; }

    int fd = hui_root_open();
    if (fd < 0) return fail("open", fd);
    struct hui_root_info info;
    int error = hui_root_read_info(fd, &info);
    if (error < 0) { close(fd); return fail("get-info", error); }
    if (operation == INFO) {
        printf("{\"abi\":%u,\"backend\":\"%s\",\"build\":\"%s\",\"state_flags\":%u,"
               "\"manager_uid\":%u,\"epoch\":\"%" PRIu64 "\",\"policy_count\":%u,"
               "\"max_policies\":%u,\"manager_signer_sha256\":\"",
               info.request.abi_version, info.backend_id, info.build_id, info.state_flags,
               info.manager_uid, (uint64_t)info.epoch, info.policy_count, info.max_policies);
        for (unsigned int i = 0; i < HUI_ROOT_SIGNER_BYTES; ++i) printf("%02x", info.manager_signer_sha256[i]);
        puts("\"}"); close(fd); return 0;
    }
    if (operation == BOOTSTRAP) {
        error = hui_root_bootstrap_manager(fd, uid, epoch, signer);
    } else if (operation == GET) {
        __u32 granted = 0;
        error = hui_root_read_policy(fd, epoch, uid, &granted);
        if (!error) printf("{\"uid\":%" PRIu64 ",\"allowed\":%u}\n", uid, granted);
    } else if (operation == SET) {
        error = hui_root_write_policy(fd, epoch, uid, allowed);
    } else {
        /* The kernel checks the current caller again, including inherited FDs.
         * Never skip GRANT_SELF even if this process happened to start as root.
         */
        error = hui_root_grant_current(fd, epoch);
        close(fd);
        if (error < 0) return fail("grant-self", error);
        uid_t ruid, euid, suid;
        gid_t rgid, egid, sgid;
        if (getresuid(&ruid, &euid, &suid) || getresgid(&rgid, &egid, &sgid) ||
            ruid || euid || suid || rgid || egid || sgid) return fail("verify-credentials", -EPERM);
        execvp(argv[4], argv + 4);
        return fail("exec", -errno);
    }
    close(fd);
    if (error < 0) return fail(argv[1] + 2, error);
    return 0;
}
