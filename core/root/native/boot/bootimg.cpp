#include <functional>
#include <sys/stat.h>
#include <memory>
#include <stdexcept>
#include <limits>

#include <libfdt.h>
#include <mincrypt/sha.h>
#include <mincrypt/sha256.h>
#include <base.hpp>

#include "bootimg.hpp"
#include "magiskboot.hpp"
#include "compress.hpp"

using namespace std;

uint32_t dyn_img_hdr::j32 = 0;
uint64_t dyn_img_hdr::j64 = 0;

#define PADDING 15

namespace {
constexpr size_t MAX_DECOMPRESSED_BYTES = 256ULL * 1024 * 1024;
struct decode_output {
    explicit decode_output(int fd) : file(fd) {}
    fd_stream file;
    size_t bytes = 0;
    bool failed = false;
    bool limited = false;
};
class bounded_decode_stream final : public stream {
public:
    explicit bounded_decode_stream(decode_output& output) : output(output) {}
    bool write(const void *data, size_t size) override {
        if (output.failed) return false;
        if (size > MAX_DECOMPRESSED_BYTES - output.bytes) {
            output.failed = output.limited = true;
            return false;
        }
        if (!output.file.write(data, size)) {
            output.failed = true;
            return false;
        }
        output.bytes += size;
        return true;
    }
private:
    decode_output& output;
};
}

static bool decompress(format_t type, int fd, const void *in, size_t size,
                       bool *limited = nullptr) {
    decode_output output(fd);
    auto ptr = get_decoder(type, make_unique<bounded_decode_stream>(output));
    bool ok = ptr && ptr->write(in, size, true);
    // Some codecs flush in their destructor; the sink limit remains active.
    ptr.reset();
    if (limited) *limited = output.limited;
    if (output.limited)
        fprintf(stderr, "! Decompressed component exceeds 256 MiB limit\n");
    return ok && !output.failed;
}

static off_t compress(format_t type, int fd, const void *in, size_t size) {
    auto prev = lseek(fd, 0, SEEK_CUR);
    {
        auto strm = get_encoder(type, make_unique<fd_stream>(fd));
        strm->write(in, size, true);
    }
    auto now = lseek(fd, 0, SEEK_CUR);
    return now - prev;
}

static void dump(void *buf, size_t size, const char *filename) {
    if (size == 0)
        return;
    int fd = creat(filename, 0644);
    xwrite(fd, buf, size);
    close(fd);
}

static size_t restore(int fd, const char *filename) {
    int ifd = xopen(filename, O_RDONLY);
    size_t size = lseek(ifd, 0, SEEK_END);
    lseek(ifd, 0, SEEK_SET);
    xsendfile(fd, ifd, nullptr, size);
    close(ifd);
    return size;
}

void dyn_img_hdr::print() {
    uint32_t ver = header_version();
    fprintf(stderr, "%-*s [%u]\n", PADDING, "HEADER_VER", ver);
    if (!is_vendor)
        fprintf(stderr, "%-*s [%u]\n", PADDING, "KERNEL_SZ", kernel_size());
    fprintf(stderr, "%-*s [%u]\n", PADDING, "RAMDISK_SZ", ramdisk_size());
    if (ver < 3)
        fprintf(stderr, "%-*s [%u]\n", PADDING, "SECOND_SZ", second_size());
    if (ver == 0)
        fprintf(stderr, "%-*s [%u]\n", PADDING, "EXTRA_SZ", extra_size());
    if (ver == 1 || ver == 2)
        fprintf(stderr, "%-*s [%u]\n", PADDING, "RECOV_DTBO_SZ", recovery_dtbo_size());
    if (ver == 2 || is_vendor)
        fprintf(stderr, "%-*s [%u]\n", PADDING, "DTB_SZ", dtb_size());

    if (uint32_t os_ver = os_version()) {
        int a,b,c,y,m = 0;
        int version = os_ver >> 11;
        int patch_level = os_ver & 0x7ff;

        a = (version >> 14) & 0x7f;
        b = (version >> 7) & 0x7f;
        c = version & 0x7f;
        fprintf(stderr, "%-*s [%d.%d.%d]\n", PADDING, "OS_VERSION", a, b, c);

        y = (patch_level >> 4) + 2000;
        m = patch_level & 0xf;
        fprintf(stderr, "%-*s [%d-%02d]\n", PADDING, "OS_PATCH_LEVEL", y, m);
    }

    fprintf(stderr, "%-*s [%u]\n", PADDING, "PAGESIZE", page_size());
    if (char *n = name()) {
        fprintf(stderr, "%-*s [%.16s]\n", PADDING, "NAME", n);
    }
    fprintf(stderr, "%-*s [%.*s%.*s]\n", PADDING, "CMDLINE",
            BOOT_ARGS_SIZE, cmdline(), BOOT_EXTRA_ARGS_SIZE, extra_cmdline());
    if (char *checksum = id()) {
        fprintf(stderr, "%-*s [", PADDING, "CHECKSUM");
        for (int i = 0; i < SHA256_DIGEST_SIZE; ++i)
            fprintf(stderr, "%02hhx", checksum[i]);
        fprintf(stderr, "]\n");
    }
}

void dyn_img_hdr::dump_hdr_file() {
    FILE *fp = xfopen(HEADER_FILE, "w");
    if (name())
        fprintf(fp, "name=%.16s\n", name());
    fprintf(fp, "cmdline=%.*s%.*s\n", BOOT_ARGS_SIZE, cmdline(), BOOT_EXTRA_ARGS_SIZE, extra_cmdline());
    uint32_t ver = os_version();
    if (ver) {
        int a, b, c, y, m;
        int version, patch_level;
        version = ver >> 11;
        patch_level = ver & 0x7ff;

        a = (version >> 14) & 0x7f;
        b = (version >> 7) & 0x7f;
        c = version & 0x7f;
        fprintf(fp, "os_version=%d.%d.%d\n", a, b, c);

        y = (patch_level >> 4) + 2000;
        m = patch_level & 0xf;
        fprintf(fp, "os_patch_level=%d-%02d\n", y, m);
    }
    fclose(fp);
}

void dyn_img_hdr::load_hdr_file() {
    parse_prop_file(HEADER_FILE, [=](string_view key, string_view value) -> bool {
        if (key == "name" && name()) {
            memset(name(), 0, 16);
            memcpy(name(), value.data(), value.length() > 15 ? 15 : value.length());
        } else if (key == "cmdline") {
            memset(cmdline(), 0, BOOT_ARGS_SIZE);
            memset(extra_cmdline(), 0, BOOT_EXTRA_ARGS_SIZE);
            if (value.length() > BOOT_ARGS_SIZE) {
                memcpy(cmdline(), value.data(), BOOT_ARGS_SIZE);
                auto len = std::min(value.length() - BOOT_ARGS_SIZE, (size_t) BOOT_EXTRA_ARGS_SIZE);
                memcpy(extra_cmdline(), &value[BOOT_ARGS_SIZE], len);
            } else {
                memcpy(cmdline(), value.data(), value.length());
            }
        } else if (key == "os_version") {
            int patch_level = os_version() & 0x7ff;
            int a, b, c;
            sscanf(value.data(), "%d.%d.%d", &a, &b, &c);
            os_version() = (((a << 14) | (b << 7) | c) << 11) | patch_level;
        } else if (key == "os_patch_level") {
            int os_ver = os_version() >> 11;
            int y, m;
            sscanf(value.data(), "%d-%d", &y, &m);
            y -= 2000;
            os_version() = (os_ver << 11) | (y << 4) | m;
        }
        return true;
    });
}

static void invalid_image(const char *reason) {
    throw std::runtime_error(std::string("Invalid boot image: ") + reason);
}

boot_img::boot_img(const char *image) {
    // Zero-length mappings abort in the generic mmap wrapper. Validate the input
    // before mapping, and leave file errors as a normal CLI/JNI failure.
    struct stat st{};
    if (stat(image, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0)
        invalid_image("missing, empty or non-regular input");
    map = mmap_data(image);
    if (!map.buf || map.sz == 0)
        invalid_image("cannot map input");
    fprintf(stderr, "Parsing boot image: [%s]\n", image);
    try {
        for (size_t offset = 0; offset < map.sz; ++offset) {
            uint8_t *addr = map.buf + offset;
            const size_t remaining = map.sz - offset;
            format_t fmt = check_fmt(addr, remaining);
            size_t wrapper = 0;
            switch (fmt) {
            case CHROMEOS:
                flags[CHROMEOS_FLAG] = true;
                wrapper = 65536;
                break;
            case DHTB:
                flags[DHTB_FLAG] = true;
                flags[SEANDROID_FLAG] = true;
                fprintf(stderr, "DHTB_HDR\n");
                wrapper = sizeof(dhtb_hdr);
                break;
            case BLOB:
                flags[BLOB_FLAG] = true;
                fprintf(stderr, "TEGRA_BLOB\n");
                wrapper = sizeof(blob_hdr);
                break;
            case AOSP:
            case AOSP_VENDOR:
                parse_image(addr, fmt);
                return;
            default:
                break;
            }
            if (wrapper) {
                if (wrapper > remaining) invalid_image("truncated wrapper");
                offset += wrapper - 1;
            }
        }
        invalid_image("no Android header");
    } catch (...) {
        delete hdr;
        hdr = nullptr;
        throw;
    }
}

boot_img::~boot_img() {
    delete hdr;
}

static int find_dtb_offset(uint8_t *buf, unsigned sz) {
    // A magic near the end of a kernel is not necessarily a full DTB header.
    size_t offset = 0;
    while (offset <= sz && sz - offset >= sizeof(fdt32_t)) {
        auto curr = static_cast<uint8_t*>(memmem(buf + offset, sz - offset,
                                                DTB_MAGIC, sizeof(fdt32_t)));
        if (!curr) return -1;
        offset = curr - buf;
        const size_t remaining = sz - offset;
        if (remaining < sizeof(fdt_header)) return -1;
        // Embedded DTBs need not be aligned; do not dereference their fields
        // through an aligned C struct pointer.
        fdt_header header;
        memcpy(&header, curr, sizeof(header));
        const uint32_t total = fdt32_to_cpu(header.totalsize);
        const uint32_t structure = fdt32_to_cpu(header.off_dt_struct);
        if (total >= sizeof(header) && total <= remaining &&
            structure <= total - sizeof(fdt32_t)) {
            fdt32_t tag;
            memcpy(&tag, curr + structure, sizeof(tag));
            if (fdt32_to_cpu(tag) == FDT_BEGIN_NODE) return offset;
        }
        ++offset;
    }
    return -1;
}

static format_t check_fmt_lg(uint8_t *buf, unsigned sz) {
    format_t fmt = check_fmt(buf, sz);
    if (fmt == LZ4_LEGACY) {
        // We need to check if it is LZ4_LG
        uint32_t off = 4;
        uint32_t block_sz;
        while (off + sizeof(block_sz) <= sz) {
            memcpy(&block_sz, buf + off, sizeof(block_sz));
            off += sizeof(block_sz);
            if (block_sz > sz - off)
                return LZ4_LG;
            off += block_sz;
        }
    }
    return fmt;
}

#define CMD_MATCH(s) BUFFER_MATCH(h->cmdline, s)

dyn_img_hdr *boot_img::create_hdr(uint8_t *addr, format_t type) {
    auto require_header = [&](size_t size) {
        if (size > map.sz - static_cast<size_t>(addr - map.buf))
            invalid_image("truncated header");
    };
    if (type == AOSP_VENDOR) {
        require_header(12);
        uint32_t version;
        memcpy(&version, addr + 8, sizeof(version));
        hdr_addr = addr;
        fprintf(stderr, "VENDOR_BOOT_HDR\n");
        if (version == 4) {
            require_header(sizeof(boot_img_hdr_vnd_v4));
            return new dyn_img_vnd_v4(addr);
        }
        if (version != 3) invalid_image("unsupported vendor header version");
        require_header(sizeof(boot_img_hdr_vnd_v3));
        return new dyn_img_vnd_v3(addr);
    }

    // v3/v4 share the version field at byte 40 but have a smaller base header
    // than v0. Check their actual layout before examining legacy name/cmdline.
    require_header(44);
    uint32_t version;
    memcpy(&version, addr + 40, sizeof(version));
    hdr_addr = addr;
    if (version == 3) {
        require_header(sizeof(boot_img_hdr_v3));
        return new dyn_img_v3(addr);
    }
    if (version == 4) {
        require_header(sizeof(boot_img_hdr_v4));
        return new dyn_img_v4(addr);
    }
    require_header(sizeof(boot_img_hdr_v0));
    auto h = reinterpret_cast<boot_img_hdr_v0*>(addr);
    if (h->page_size >= 0x02000000) {
        require_header(sizeof(boot_img_hdr_pxa));
        fprintf(stderr, "PXA_BOOT_HDR\n");
        return new dyn_img_pxa(addr);
    }
    size_t wrapper = 0;
    if (CMD_MATCH(NOOKHD_RL_MAGIC) || CMD_MATCH(NOOKHD_GL_MAGIC) ||
        CMD_MATCH(NOOKHD_GR_MAGIC) || CMD_MATCH(NOOKHD_EB_MAGIC) ||
        CMD_MATCH(NOOKHD_ER_MAGIC)) {
        flags[NOOKHD_FLAG] = true;
        fprintf(stderr, "NOOKHD_LOADER\n");
        wrapper = NOOKHD_PRE_HEADER_SZ;
    } else if (memcmp(h->name, ACCLAIM_MAGIC, 10) == 0) {
        flags[ACCLAIM_FLAG] = true;
        fprintf(stderr, "ACCLAIM_LOADER\n");
        wrapper = ACCLAIM_PRE_HEADER_SZ;
    }
    if (wrapper) {
        require_header(wrapper);
        addr += wrapper;
        require_header(sizeof(boot_img_hdr_v0));
        h = reinterpret_cast<boot_img_hdr_v0*>(addr);
        hdr_addr = addr;
    }
    switch (h->header_version) {
    case 1:
        require_header(sizeof(boot_img_hdr_v1));
        return new dyn_img_v1(addr);
    case 2:
        require_header(sizeof(boot_img_hdr_v2));
        return new dyn_img_v2(addr);
    default:
        // Some v0 vendors use this union as an extra_size rather than version.
        return new dyn_img_v0(addr);
    }
}

void boot_img::parse_image(uint8_t *addr, format_t type) {
    hdr = create_hdr(addr, type);
    const size_t available = map.sz - static_cast<size_t>(hdr_addr - map.buf);
    const uint32_t page = hdr->page_size();
    if (page < 512 || page > 65536 || (page & (page - 1)) != 0)
        invalid_image("invalid page size");
    const size_t header_space = hdr->hdr_space();
    if (header_space < hdr->hdr_size() || header_space > available)
        invalid_image("truncated header page");
    if ((hdr->is_vendor || hdr->header_version() != 0) &&
        (hdr->header_size() < hdr->hdr_size() || hdr->header_size() > header_space))
        invalid_image("invalid declared header size");

    if (char *id = hdr->id()) {
        for (int i = SHA_DIGEST_SIZE + 4; i < SHA256_DIGEST_SIZE; ++i) {
            if (id[i]) {
                flags[SHA256_FLAG] = true;
                break;
            }
        }
    }

    hdr->print();

    size_t off = header_space;
    auto block = [&](uint32_t size) {
        if (off > available || size > available - off)
            invalid_image("section exceeds input");
        uint8_t *data = hdr_addr + off;
        const size_t end = off + size;
        const size_t padding = (page - end % page) % page;
        if (padding > available - end)
            invalid_image("truncated section padding");
        off = end + padding;
        return data;
    };
    kernel = block(hdr->kernel_size());
    ramdisk = block(hdr->ramdisk_size());
    second = block(hdr->second_size());
    extra = block(hdr->extra_size());
    if (hdr->recovery_dtbo_size() && hdr->recovery_dtbo_offset() != off)
        invalid_image("inconsistent recovery DTBO offset");
    recovery_dtbo = block(hdr->recovery_dtbo_size());
    dtb = block(hdr->dtb_size());
    ignore = hdr_addr + off;
    block(hdr->signature_size());
    block(hdr->vendor_ramdisk_table_size());
    block(hdr->bootconfig_size());
    ignore_size = hdr_addr + off - ignore;

    if (auto size = hdr->kernel_size()) {
        if (int dtb_off = find_dtb_offset(kernel, size); dtb_off > 0) {
            kernel_dtb = kernel + dtb_off;
            hdr->kernel_dt_size = size - dtb_off;
            hdr->kernel_size() = dtb_off;
            fprintf(stderr, "%-*s [%u]\n", PADDING, "KERNEL_DTB_SZ", hdr->kernel_dt_size);
        }

        k_fmt = check_fmt_lg(kernel, hdr->kernel_size());
        if (k_fmt == MTK) {
            fprintf(stderr, "MTK_KERNEL_HDR\n");
            flags[MTK_KERNEL] = true;
            if (hdr->kernel_size() < sizeof(mtk_hdr))
                invalid_image("truncated MTK kernel header");
            k_hdr = reinterpret_cast<mtk_hdr *>(kernel);
            fprintf(stderr, "%-*s [%u]\n", PADDING, "SIZE", k_hdr->size);
            fprintf(stderr, "%-*s [%.32s]\n", PADDING, "NAME", k_hdr->name);
            kernel += sizeof(mtk_hdr);
            hdr->kernel_size() -= sizeof(mtk_hdr);
            k_fmt = check_fmt_lg(kernel, hdr->kernel_size());
        }
        if (k_fmt == ZIMAGE) {
            if (hdr->kernel_size() < sizeof(zimage_hdr))
                invalid_image("truncated zImage header");
            z_hdr = reinterpret_cast<zimage_hdr *>(kernel);
            if (z_hdr->end < z_hdr->start || z_hdr->end - z_hdr->start < 256 ||
                z_hdr->end - z_hdr->start > hdr->kernel_size())
                invalid_image("invalid zImage extent");
            if (void *gzip_offset = memmem(kernel, hdr->kernel_size(), GZIP1_MAGIC "\x08\x00", 4)) {
                fprintf(stderr, "ZIMAGE_KERNEL\n");
                z_info.hdr_sz = (uint8_t *) gzip_offset - kernel;

                // Find end of piggy
                uint32_t zImage_size = z_hdr->end - z_hdr->start;
                uint32_t piggy_end = zImage_size;
                uint32_t offsets[16];
                memcpy(offsets, kernel + zImage_size - sizeof(offsets), sizeof(offsets));
                for (int i = 15; i >= 0; --i) {
                    if (offsets[i] > (zImage_size - 0xFF) && offsets[i] < zImage_size) {
                        piggy_end = offsets[i];
                        break;
                    }
                }

                if (piggy_end == zImage_size) {
                    fprintf(stderr, "! Could not find end of zImage piggy, keeping raw kernel\n");
                } else {
                    if (piggy_end <= z_info.hdr_sz || piggy_end - z_info.hdr_sz < 4)
                        invalid_image("invalid zImage payload");
                    flags[ZIMAGE_KERNEL] = true;
                    z_info.tail = kernel + piggy_end;
                    z_info.tail_sz = hdr->kernel_size() - piggy_end;
                    kernel += z_info.hdr_sz;
                    hdr->kernel_size() = piggy_end - z_info.hdr_sz;
                    k_fmt = check_fmt_lg(kernel, hdr->kernel_size());
                }
            } else {
                fprintf(stderr, "! Could not find zImage gzip piggy, keeping raw kernel\n");
            }
        }
        fprintf(stderr, "%-*s [%s]\n", PADDING, "KERNEL_FMT", fmt2name[k_fmt]);
    }
    if (auto size = hdr->ramdisk_size()) {
        if (hdr->is_vendor && hdr->header_version() >= 4) {
            // v4 vendor boot contains multiple ramdisks
            // Do not try to mess with it for now
            r_fmt = UNKNOWN;
        } else {
            r_fmt = check_fmt_lg(ramdisk, size);
        }
        if (r_fmt == MTK) {
            fprintf(stderr, "MTK_RAMDISK_HDR\n");
            flags[MTK_RAMDISK] = true;
            if (hdr->ramdisk_size() < sizeof(mtk_hdr))
                invalid_image("truncated MTK ramdisk header");
            r_hdr = reinterpret_cast<mtk_hdr *>(ramdisk);
            fprintf(stderr, "%-*s [%u]\n", PADDING, "SIZE", r_hdr->size);
            fprintf(stderr, "%-*s [%.32s]\n", PADDING, "NAME", r_hdr->name);
            ramdisk += sizeof(mtk_hdr);
            hdr->ramdisk_size() -= sizeof(mtk_hdr);
            r_fmt = check_fmt_lg(ramdisk, hdr->ramdisk_size());
        }
        fprintf(stderr, "%-*s [%s]\n", PADDING, "RAMDISK_FMT", fmt2name[r_fmt]);
    }
    if (!hdr->is_vendor && hdr->ramdisk_size() == 0 && hdr->header_version() == 4) {
        // When a v4 boot image does not contain ramdisk, we will have to create
        // the CPIO from scratch. However, since this ramdisk will have to be merged
        // with other vendor ramdisks, it has to use the exact same compression method.
        // v4 GKIs are required to use lz4 (legacy), so hardcode it here.
        r_fmt = LZ4_LEGACY;
    }
    if (auto size = hdr->extra_size()) {
        e_fmt = check_fmt_lg(extra, size);
        fprintf(stderr, "%-*s [%s]\n", PADDING, "EXTRA_FMT", fmt2name[e_fmt]);
    }

    if (off < available) {
        tail = hdr_addr + off;
        tail_size = map.buf + map.sz - tail;

        // Check special flags
        if (tail_size >= 16 && BUFFER_MATCH(tail, SEANDROID_MAGIC)) {
            fprintf(stderr, "SAMSUNG_SEANDROID\n");
            flags[SEANDROID_FLAG] = true;
        } else if (tail_size >= 16 && BUFFER_MATCH(tail, LG_BUMP_MAGIC)) {
            fprintf(stderr, "LG_BUMP_IMAGE\n");
            flags[LG_BUMP_FLAG] = true;
        }

        // A footer is recognized even when its metadata is malformed, so
        // repack can refuse it instead of dropping its verification data.
        if (tail_size >= sizeof(AvbFooter)) {
            auto footer = map.buf + map.sz - sizeof(AvbFooter);
            if (BUFFER_MATCH(footer, AVB_FOOTER_MAGIC)) {
                avb_footer = reinterpret_cast<AvbFooter*>(footer);
                const uint64_t meta_offset = __builtin_bswap64(avb_footer->vbmeta_offset);
                const uint64_t meta_size = __builtin_bswap64(avb_footer->vbmeta_size);
                const uint64_t data_end = footer - hdr_addr;
                if (meta_size >= sizeof(AvbVBMetaImageHeader) &&
                    meta_offset <= data_end && meta_size <= data_end - meta_offset &&
                    BUFFER_MATCH(hdr_addr + meta_offset, AVB_MAGIC)) {
                    fprintf(stderr, "VBMETA\n");
                    flags[AVB_FLAG] = true;
                    vbmeta = reinterpret_cast<AvbVBMetaImageHeader*>(hdr_addr + meta_offset);
                } else {
                    fprintf(stderr, "! Invalid AVB metadata; repack is unsupported\n");
                }
            }
        }
    }
}

int split_image_dtb(const char *filename) {
    auto img = mmap_data(filename);

    if (int off = find_dtb_offset(img.buf, img.sz); off > 0) {
        format_t fmt = check_fmt_lg(img.buf, img.sz);
        if (COMPRESSED(fmt)) {
            int fd = creat(KERNEL_FILE, 0644);
            bool ok = decompress(fmt, fd, img.buf, off);
            close(fd);
            if (!ok) { unlink(KERNEL_FILE); return 1; }
        } else {
            dump(img.buf, off, KERNEL_FILE);
        }
        dump(img.buf + off, img.sz - off, KER_DTB_FILE);
        return 0;
    } else {
        fprintf(stderr, "Cannot find DTB in %s\n", filename);
        return 1;
    }
}

int unpack(const char *image, bool skip_decomp, bool hdr) {
    boot_img boot(image);

    if (hdr)
        boot.hdr->dump_hdr_file();

    // Dump kernel
    if (!skip_decomp && COMPRESSED(boot.k_fmt)) {
        if (boot.hdr->kernel_size() != 0) {
            int fd = creat(KERNEL_FILE, 0644);
            bool ok = decompress(boot.k_fmt, fd, boot.kernel, boot.hdr->kernel_size());
            close(fd);
            if (!ok) { unlink(KERNEL_FILE); return 1; }
        }
    } else {
        dump(boot.kernel, boot.hdr->kernel_size(), KERNEL_FILE);
    }

    // Dump kernel_dtb
    dump(boot.kernel_dtb, boot.hdr->kernel_dt_size, KER_DTB_FILE);

    // Dump ramdisk
    //
    // 这里不再信任格式探测结果。
    //
    // check_fmt_lg() 靠遍历 LZ4 block 头区分 legacy / lg，只要最后一个 block
    // 的长度看起来越界就判成 LZ4_LG。这个判据在部分 v4 镜像上会误判，
    // 于是一次解压直接产出 **0 字节的 ramdisk.cpio**，后面所有 cpio 操作全挂，
    // 表现为「ramdisk 里没有 init」。
    //
    // 真机复现：同一份 stock.img（md5 完全一致），有时 RAMDISK_FMT=[lz4_legacy]
    // 正常出 6.2MB，有时 [lz4_lg] 只出 0 字节。
    //
    // 所以改成：先按探测结果解，结果为空就依次试其它压缩格式，
    // 谁解出数据就用谁。对刷机这种一次性的关键操作，多试几种格式的成本可以忽略。
    if (!skip_decomp && COMPRESSED(boot.r_fmt)) {
        if (boot.hdr->ramdisk_size() != 0) {
            const format_t candidates[] = {
                boot.r_fmt, LZ4_LEGACY, LZ4, LZ4_LG, GZIP, XZ
            };
            bool ok = false;
            for (format_t f : candidates) {
                int fd = creat(RAMDISK_FILE, 0644);
                bool limited = false;
                bool decoded = decompress(f, fd, boot.ramdisk, boot.hdr->ramdisk_size(), &limited);
                close(fd);
                if (limited) { unlink(RAMDISK_FILE); return 1; }

                struct stat st{};
                bool has_data = decoded && (stat(RAMDISK_FILE, &st) == 0) && st.st_size > 0;
                if (has_data) {
                    if (f != boot.r_fmt) {
                        fprintf(stderr, "! ramdisk 按 %s 解压成功（探测结果是 %s）\n",
                                fmt2name[f], fmt2name[boot.r_fmt]);
                    }
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                fprintf(stderr, "! 所有压缩格式都未能解出 ramdisk\n");
                unlink(RAMDISK_FILE);
                return 1;
            }
        }
    } else {
        dump(boot.ramdisk, boot.hdr->ramdisk_size(), RAMDISK_FILE);
    }

    // Dump second
    dump(boot.second, boot.hdr->second_size(), SECOND_FILE);

    // Dump extra
    if (!skip_decomp && COMPRESSED(boot.e_fmt)) {
        if (boot.hdr->extra_size() != 0) {
            int fd = creat(EXTRA_FILE, 0644);
            bool ok = decompress(boot.e_fmt, fd, boot.extra, boot.hdr->extra_size());
            close(fd);
            if (!ok) { unlink(EXTRA_FILE); return 1; }
        }
    } else {
        dump(boot.extra, boot.hdr->extra_size(), EXTRA_FILE);
    }

    // Dump recovery_dtbo
    dump(boot.recovery_dtbo, boot.hdr->recovery_dtbo_size(), RECV_DTBO_FILE);

    // Dump dtb
    dump(boot.dtb, boot.hdr->dtb_size(), DTB_FILE);

    return boot.flags[CHROMEOS_FLAG] ? 2 : 0;
}

#define file_align_with(page_size) \
write_zero(fd, align_padding(lseek(fd, 0, SEEK_CUR) - off.header, page_size))

#define file_align() file_align_with(boot.hdr->page_size())

int repack(const char *src_img, const char *out_img, bool skip_comp) {
    const boot_img boot(src_img);
    // The engine has no AVB descriptor rebuild/signing implementation. Copying
    // an old vbmeta or deleting its footer would produce misleading output.
    // Refuse before opening the output, including a pre-existing destination.
    if (boot.avb_footer ||
        (!boot.hdr->is_vendor && boot.hdr->header_version() == 4 &&
         boot.hdr->signature_size() != 0)) {
        fprintf(stderr, "! Repack refused: AVB/boot signature metadata requires rebuilding and signing; output unchanged\n");
        return 1;
    }
    struct stat source_stat{}, output_stat{};
    if (stat(src_img, &source_stat) != 0) {
        fprintf(stderr, "! Cannot stat source image\n");
        return 1;
    }
    if (stat(out_img, &output_stat) == 0 &&
        source_stat.st_dev == output_stat.st_dev &&
        source_stat.st_ino == output_stat.st_ino) {
        fprintf(stderr, "! Repack refused: source and output refer to the same image\n");
        return 1;
    }
    fprintf(stderr, "Repack to boot image: [%s]\n", out_img);

    struct {
        uint32_t header;
        uint32_t kernel;
        uint32_t ramdisk;
        uint32_t second;
        uint32_t extra;
        uint32_t dtb;
        uint32_t total;
    } off{};

    // Create a new boot header and reset sizes
    auto hdr = std::unique_ptr<dyn_img_hdr>(boot.hdr->clone());
    hdr->kernel_size() = 0;
    hdr->ramdisk_size() = 0;
    hdr->second_size() = 0;
    hdr->dtb_size() = 0;
    hdr->kernel_dt_size = 0;

    if (access(HEADER_FILE, R_OK) == 0)
        hdr->load_hdr_file();

    /***************
     * Write blocks
     ***************/

    // Create new image
    int fd = creat(out_img, 0644);
    if (fd < 0) {
        fprintf(stderr, "! Cannot create output image\n");
        return 1;
    }

    if (boot.flags[DHTB_FLAG]) {
        // Skip DHTB header
        write_zero(fd, sizeof(dhtb_hdr));
    } else if (boot.flags[BLOB_FLAG]) {
        xwrite(fd, boot.map.buf, sizeof(blob_hdr));
    } else if (boot.flags[NOOKHD_FLAG]) {
        xwrite(fd, boot.map.buf, NOOKHD_PRE_HEADER_SZ);
    } else if (boot.flags[ACCLAIM_FLAG]) {
        xwrite(fd, boot.map.buf, ACCLAIM_PRE_HEADER_SZ);
    }

    // Copy raw header
    //
    // ⚠️ 这里必须写 clone 出来的 hdr，不是 boot.hdr_addr。
    //
    // 上面 clone 之后把 kernel_size / ramdisk_size / second_size / dtb_size
    // 全部清零，再在写入各组件时回填成**新的**大小；但如果这里写的是原始镜像
    // 的头部指针 boot.hdr_addr，那些回填就全丢了 —— 输出镜像的头部仍然声明
    // 旧的 ramdisk_size。
    //
    // 后果（真机实测）：
    //   修改 ramdisk 后 repack，打印 RAMDISK_SZ [1671402]（新值），
    //   文件大小 1,680,192 也对得上，但头部写的是 [3293170]（旧值）。
    //   再拿这个镜像去 unpack，就会按旧长度读到文件末尾之外，直接卡死。
    // 先用原厂头部占位；真正的头部（含新的各段大小）在函数末尾
    // 通过 mmap(MAP_SHARED) 回填。这样即使中途失败，文件里也是一份合法头部。
    off.header = lseek(fd, 0, SEEK_CUR);
    xwrite(fd, boot.hdr_addr, hdr->hdr_space());

    // kernel
    off.kernel = lseek(fd, 0, SEEK_CUR);
    if (boot.flags[MTK_KERNEL]) {
        // Copy MTK headers
        xwrite(fd, boot.k_hdr, sizeof(mtk_hdr));
    }
    if (boot.flags[ZIMAGE_KERNEL]) {
        // Copy zImage headers
        xwrite(fd, boot.z_hdr, boot.z_info.hdr_sz);
    }
    if (access(KERNEL_FILE, R_OK) == 0) {
        auto m = mmap_data(KERNEL_FILE);
        if (!skip_comp && !COMPRESSED_ANY(check_fmt(m.buf, m.sz)) && COMPRESSED(boot.k_fmt)) {
            // Always use zopfli for zImage compression
            auto fmt = (boot.flags[ZIMAGE_KERNEL] && boot.k_fmt == GZIP) ? ZOPFLI : boot.k_fmt;
            hdr->kernel_size() = compress(fmt, fd, m.buf, m.sz);
        } else {
            hdr->kernel_size() = xwrite(fd, m.buf, m.sz);
        }

        if (boot.flags[ZIMAGE_KERNEL]) {
            if (boot.hdr->kernel_size() < sizeof(uint32_t) ||
                hdr->kernel_size() > boot.hdr->kernel_size() - sizeof(uint32_t)) {
                fprintf(stderr, "! Recompressed kernel is too large, using original kernel\n");
                ftruncate64(fd, lseek64(fd, - (off64_t) hdr->kernel_size(), SEEK_CUR));
                xwrite(fd, boot.kernel, boot.hdr->kernel_size());
            } else {
                // Pad zeros to make sure the zImage file size does not change
                // Also ensure the last 4 bytes are the uncompressed vmlinux size
                uint32_t sz = m.sz;
                write_zero(fd, boot.hdr->kernel_size() - hdr->kernel_size() - sizeof(sz));
                xwrite(fd, &sz, sizeof(sz));
            }

            // zImage size shall remain the same
            hdr->kernel_size() = boot.hdr->kernel_size();
        }
    }
    if (boot.flags[ZIMAGE_KERNEL]) {
        // Copy zImage tail and adjust size accordingly
        hdr->kernel_size() += boot.z_info.hdr_sz;
        hdr->kernel_size() += xwrite(fd, boot.z_info.tail, boot.z_info.tail_sz);
    }

    // kernel dtb
    if (access(KER_DTB_FILE, R_OK) == 0)
        hdr->kernel_size() += restore(fd, KER_DTB_FILE);
    file_align();

    // ramdisk
    off.ramdisk = lseek(fd, 0, SEEK_CUR);
    if (boot.flags[MTK_RAMDISK]) {
        // Copy MTK headers
        xwrite(fd, boot.r_hdr, sizeof(mtk_hdr));
    }
    if (access(RAMDISK_FILE, R_OK) == 0) {
        auto m = mmap_data(RAMDISK_FILE);
        if (!skip_comp && !COMPRESSED_ANY(check_fmt(m.buf, m.sz)) && COMPRESSED(boot.r_fmt)) {
            hdr->ramdisk_size() = compress(boot.r_fmt, fd, m.buf, m.sz);
        } else {
            hdr->ramdisk_size() = xwrite(fd, m.buf, m.sz);
        }
        file_align();
    }

    // second
    off.second = lseek(fd, 0, SEEK_CUR);
    if (access(SECOND_FILE, R_OK) == 0) {
        hdr->second_size() = restore(fd, SECOND_FILE);
        file_align();
    }

    // extra
    off.extra = lseek(fd, 0, SEEK_CUR);
    if (access(EXTRA_FILE, R_OK) == 0) {
        auto m = mmap_data(EXTRA_FILE);
        if (!skip_comp && !COMPRESSED_ANY(check_fmt(m.buf, m.sz)) && COMPRESSED(boot.e_fmt)) {
            hdr->extra_size() = compress(boot.e_fmt, fd, m.buf, m.sz);
        } else {
            hdr->extra_size() = xwrite(fd, m.buf, m.sz);
        }
        file_align();
    }

    // recovery_dtbo
    if (access(RECV_DTBO_FILE, R_OK) == 0) {
        hdr->recovery_dtbo_offset() = lseek(fd, 0, SEEK_CUR);
        hdr->recovery_dtbo_size() = restore(fd, RECV_DTBO_FILE);
        file_align();
    }

    // dtb
    off.dtb = lseek(fd, 0, SEEK_CUR);
    if (access(DTB_FILE, R_OK) == 0) {
        hdr->dtb_size() = restore(fd, DTB_FILE);
        file_align();
    }

    // Directly copy ignored blobs
    if (boot.ignore_size) {
        // ignore_size should already be aligned
        xwrite(fd, boot.ignore, boot.ignore_size);
    }

    // Proprietary stuffs
    if (boot.flags[SEANDROID_FLAG]) {
        xwrite(fd, SEANDROID_MAGIC, 16);
        if (boot.flags[DHTB_FLAG]) {
            xwrite(fd, "\xFF\xFF\xFF\xFF", 4);
        }
    } else if (boot.flags[LG_BUMP_FLAG]) {
        xwrite(fd, LG_BUMP_MAGIC, 16);
    }

    off.total = lseek(fd, 0, SEEK_CUR);
    file_align();


    close(fd);

    /******************
     * Patch the image
     ******************/

    // Map output image as rw
    auto out = mmap_data(out_img, true);

    // MTK headers
    if (boot.flags[MTK_KERNEL]) {
        auto m_hdr = reinterpret_cast<mtk_hdr *>(out.buf + off.kernel);
        m_hdr->size = hdr->kernel_size();
        hdr->kernel_size() += sizeof(mtk_hdr);
    }
    if (boot.flags[MTK_RAMDISK]) {
        auto m_hdr = reinterpret_cast<mtk_hdr *>(out.buf + off.ramdisk);
        m_hdr->size = hdr->ramdisk_size();
        hdr->ramdisk_size() += sizeof(mtk_hdr);
    }

    // Make sure header size matches
    hdr->header_size() = hdr->hdr_size();

    // Update checksum
    if (char *id = hdr->id()) {
        HASH_CTX ctx;
        boot.flags[SHA256_FLAG] ? SHA256_init(&ctx) : SHA_init(&ctx);
        uint32_t size = hdr->kernel_size();
        HASH_update(&ctx, out.buf + off.kernel, size);
        HASH_update(&ctx, &size, sizeof(size));
        size = hdr->ramdisk_size();
        HASH_update(&ctx, out.buf + off.ramdisk, size);
        HASH_update(&ctx, &size, sizeof(size));
        size = hdr->second_size();
        HASH_update(&ctx, out.buf + off.second, size);
        HASH_update(&ctx, &size, sizeof(size));
        size = hdr->extra_size();
        if (size) {
            HASH_update(&ctx, out.buf + off.extra, size);
            HASH_update(&ctx, &size, sizeof(size));
        }
        uint32_t ver = hdr->header_version();
        if (ver == 1 || ver == 2) {
            size = hdr->recovery_dtbo_size();
            HASH_update(&ctx, out.buf + hdr->recovery_dtbo_offset(), size);
            HASH_update(&ctx, &size, sizeof(size));
        }
        if (ver == 2) {
            size = hdr->dtb_size();
            HASH_update(&ctx, out.buf + off.dtb, size);
            HASH_update(&ctx, &size, sizeof(size));
        }
        memset(id, 0, BOOT_ID_SIZE);
        memcpy(id, HASH_final(&ctx), boot.flags[SHA256_FLAG] ? SHA256_DIGEST_SIZE : SHA_DIGEST_SIZE);
    }

    // Print new header info
    hdr->print();

    // Copy main header
    memcpy(out.buf + off.header, hdr->raw_hdr(), hdr->hdr_size());

    if (boot.flags[DHTB_FLAG]) {
        // DHTB header
        auto d_hdr = reinterpret_cast<dhtb_hdr *>(out.buf);
        memcpy(d_hdr, DHTB_MAGIC, 8);
        d_hdr->size = off.total - sizeof(dhtb_hdr);
        SHA256_hash(out.buf + sizeof(dhtb_hdr), d_hdr->size, d_hdr->checksum);
    } else if (boot.flags[BLOB_FLAG]) {
        // Blob header
        auto b_hdr = reinterpret_cast<blob_hdr *>(out.buf);
        b_hdr->size = off.total - sizeof(blob_hdr);
    }
    return 0;
}
