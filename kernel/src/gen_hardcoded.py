import struct, sys, os

# 硬编码我们需要的符号名
NEEDED_SYMS = ["_printk", "misc_register", "misc_deregister", "prepare_creds", "commit_creds"]

ELF_HDR = struct.Struct("<16sHHIQQQIHHHHHH")
SHDR = struct.Struct("<IIQQQQIIQQ")
SYM = struct.Struct("<IBBHQQ")

def parse_elf_sections(buf):
    (ident, e_type, e_machine, e_version, e_entry, e_phoff, e_shoff, e_flags,
     e_ehsize, e_phentsize, e_phnum, e_shentsize, e_shnum, e_shstrndx) = ELF_HDR.unpack_from(buf, 0)
    if ident[:4] != b"\x7fELF" or ident[4] != 2: raise SystemExit("不是 ELF64")
    shdrs = [SHDR.unpack_from(buf, e_shoff + i * e_shentsize) for i in range(e_shnum)]
    shstr = shdrs[e_shstrndx]; shstrtab = buf[shstr[4]:shstr[4] + shstr[5]]
    def name_of(sh):
        end = shstrtab.find(b"\0", sh[0])
        return shstrtab[sh[0]:end].decode("utf-8", "replace")
    return {name_of(sh): i for i, sh in enumerate(shdrs)}, shdrs

def get_syms_from_vmlinux(vmlinux_path):
    with open(vmlinux_path, "rb") as f: buf = f.read()
    secs, shdrs = parse_elf_sections(buf)
    if ".symtab" not in secs or ".strtab" not in secs: raise SystemExit("vmlinux 没有 .symtab")
    sym_sh = shdrs[secs[".symtab"]]; str_sh = shdrs[secs[".strtab"]]; strtab = buf[str_sh[4]:str_sh[4] + str_sh[5]]
    out = {}
    for i in range(sym_sh[5] // SYM.size):
        st_name, st_info, st_other, st_shndx, st_value, st_size = SYM.unpack_from(buf, sym_sh[4] + i * SYM.size)
        if st_shndx == 0 or not st_value: continue
        end = strtab.find(b"\0", st_name); name = strtab[st_name:end].decode("utf-8", "replace")
        if name in NEEDED_SYMS and name not in out: out[name] = st_value
    return out

def main():
    # 尝试找 vmlinux
    paths = ["~/boot_work/kernel_extracted", "~/boot_work/vmlinux_phone", "~/vmlinux_phone"]
    vmlinux_path = None
    for p in paths:
        p = os.path.expanduser(p)
        if os.path.exists(p):
            vmlinux_path = p; break

    if not vmlinux_path:
        raise SystemExit("❌ 找不到 vmlinux！请确认你之前提取的 kernel_extracted 在哪。")

    syms = get_syms_from_vmlinux(vmlinux_path)
    # GKI 6.12 的默认基址
    base = 0xffffffc080000000
    text = syms.get("_text") # 可能没有，如果没有就用 base
    
    lines = ["#ifndef HUIJUI_HARDCODED_H", "#define HUIJUI_HARDCODED_H",
             "struct hj_sym_entry { const char *name; unsigned long addr; };",
             "static const struct hj_sym_entry hj_sym_tab[] = {"]
    
    count = 0
    for name in NEEDED_SYMS:
        v = syms.get(name)
        if v is not None:
            # 如果 vmlinux 里的地址已经是绝对地址，直接用；否则加上 base（取决于提取的方式）
            # 一般 vmlinux 里的 st_value 就是虚拟地址
            lines.append(f'    {{ "{name}", 0x{v:x}UL }},')
            count += 1
    
    lines += ["};", f"#define HJ_SYM_COUNT {count}", "#endif"]
    with open("huijui_hardcoded.h", "w") as f: f.write("\n".join(lines) + "\n")
    print(f"✅ 成功生成 huijui_hardcoded.h (包含 {count} 个符号)")

if __name__ == "__main__": main()
