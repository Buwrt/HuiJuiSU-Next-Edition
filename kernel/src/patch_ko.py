import argparse, os, struct, sys
ELF_HDR = struct.Struct("<16sHHIQQQIHHHHHH")
SHDR = struct.Struct("<IIQQQQIIQQ")
def sections(buf):
    (ident, e_type, e_machine, e_version, e_entry, e_phoff, e_shoff, e_flags, e_ehsize, e_phentsize, e_phnum, e_shentsize, e_shnum, e_shstrndx) = ELF_HDR.unpack_from(buf, 0)
    if ident[:4] != b"\x7fELF" or ident[4] != 2: sys.exit("不是 ELF64")
    sh = [SHDR.unpack_from(buf, e_shoff + i * e_shentsize) for i in range(e_shnum)]
    sstr = buf[sh[e_shstrndx][4]:sh[e_shstrndx][4] + sh[e_shstrndx][5]]
    def nm(s):
        end = sstr.find(b"\0", s[0])
        return sstr[s[0]:end].decode("utf-8", "replace")
    return e_shoff, e_shentsize, sh, {nm(s): i for i, s in enumerate(sh)}
def show(buf):
    _, _, sh, idx = sections(buf)
    if ".modinfo" not in idx: return None
    s = sh[idx[".modinfo"]]
    for e in buf[s[4]:s[4] + s[5]].split(b"\0"):
        if e.startswith(b"vermagic="): return e[9:].decode("utf-8", "replace")
    return None
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("ko"); ap.add_argument("--vermagic-full"); ap.add_argument("--zero-versions", action="store_true"); ap.add_argument("-o", "--output")
    a = ap.parse_args()
    buf = bytearray(open(a.ko, "rb").read())
    e_shoff, e_shentsize, sh, idx = sections(buf)
    target = a.vermagic_full
    s = sh[idx[".modinfo"]]
    entries = [x for x in buf[s[4]:s[4] + s[5]].split(b"\0") if x and not x.startswith(b"vermagic=")]
    entries.append(("vermagic=" + target).encode())
    blob = b"\0".join(entries) + b"\0"
    if len(blob) <= s[5]:
        start = s[4]; buf[start:start + s[5]] = blob + b"\0" * (s[5] - len(blob))
    else:
        at = (len(buf) + 7) & ~7; buf += b"\0" * (at - len(buf)) + blob
        f = list(s); f[4] = at; f[5] = len(blob); SHDR.pack_into(buf, e_shoff + idx[".modinfo"] * e_shentsize, *f)
    if a.zero_versions and "__versions" in idx:
        s2 = sh[idx["__versions"]]; f = list(s2); f[5] = 0; SHDR.pack_into(buf, e_shoff + idx["__versions"] * e_shentsize, *f)
    out = a.output or a.ko
    open(out, "wb").write(buf)
    print("写出:", out); print("复核 vermagic:", show(bytes(buf)))
if __name__ == "__main__": main()
