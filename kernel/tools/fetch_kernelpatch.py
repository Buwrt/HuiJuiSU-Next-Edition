#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""拉取 KernelPatch 发布二进制，供 HuiJuiSU Next Edition 修补 boot 内核镜像使用。

来源：https://github.com/bmax121/KernelPatch/releases
产出：
  app/src/main/assets/kp/kpimg          内核补丁核心镜像
  app/src/main/assets/kp/kptools        kptools（Android arm64 可执行）
  app/src/main/assets/kp/<kmi>_kernelpatch.ko   （可选，jailbreak 兼容资产）
  app/src/main/assets/kp/kpimg.version          版本与 SHA256 校验清单
  app/src/main/cpp/kp_version.h                 与 kpimg 同步的 SuperCall 版本码

用法：
  python3 kernel/tools/fetch_kernelpatch.py
  python3 kernel/tools/fetch_kernelpatch.py --version 0.13.9
  python3 kernel/tools/fetch_kernelpatch.py --skip-ko

注意：kpimg 与 app/src/main/cpp/kp_version.h 的版本必须完全一致，
否则 SuperCall 会被内核以版本不符拒绝。二进制按 .gitignore 不入库。
"""

import argparse
import hashlib
import pathlib
import re
import sys
import urllib.error
import urllib.request

REPO = "bmax121/KernelPatch"
DEFAULT_VERSION = "0.13.9"
KMI_LIST = [
    "android12-5.10",
    "android13-5.10",
    "android13-5.15",
    "android14-5.15",
    "android14-6.1",
    "android15-6.6",
    "android16-6.12",
    "android17-6.18",
]
ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app" / "src" / "main" / "assets" / "kp"
VERSION_HEADER = ROOT / "app" / "src" / "main" / "cpp" / "kp_version.h"

VERSION_HEADER_TEMPLATE = """/* SPDX-License-Identifier: GPL-2.0-or-later */
/*
 * KernelPatch 版本码，必须与 app/src/main/assets/kp/kpimg 的发布版本一致。
 * 本文件由 kernel/tools/fetch_kernelpatch.py 自动生成，请勿手改。
 * KernelPatch 版本：{version}
 */
#ifndef HUIJUI_KP_VERSION_H_
#define HUIJUI_KP_VERSION_H_

#define MAJOR {major}
#define MINOR {minor}
#define PATCH {patch}

#endif /* HUIJUI_KP_VERSION_H_ */
"""


def sha256(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, dest: pathlib.Path, optional: bool = False,
             skip_existing: bool = True) -> bool:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if skip_existing and dest.is_file() and dest.stat().st_size > 0:
        print("  已存在 {} ({} 字节)，跳过下载；需更新请加 --force".format(
            dest.name, dest.stat().st_size))
        return True
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "HuiJuiSU-KP-Fetch/1.0"})
        with urllib.request.urlopen(req, timeout=90) as resp, tmp.open("wb") as out:
            while True:
                chunk = resp.read(1024 * 1024)
                if not chunk:
                    break
                out.write(chunk)
        if tmp.stat().st_size == 0:
            raise OSError("下载内容为空")
        tmp.replace(dest)
        print("  已下载 {} -> {} ({} 字节)".format(url.rsplit("/", 1)[-1], dest.name, dest.stat().st_size))
        return True
    except (urllib.error.URLError, urllib.error.HTTPError, OSError) as exc:
        tmp.unlink(missing_ok=True)
        if optional:
            print("  跳过可选资产 {}：{}".format(url.rsplit("/", 1)[-1], exc))
            return False
        print("  下载失败 {}：{}".format(url, exc), file=sys.stderr)
        raise


def parse_version(version: str):
    m = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", version.strip())
    if not m:
        raise ValueError("版本号格式应为 x.y.z，例如 0.13.9")
    return tuple(int(x) for x in m.groups())


def main() -> int:
    parser = argparse.ArgumentParser(description="拉取 KernelPatch 二进制并同步 SuperCall 版本码")
    parser.add_argument("--version", default=DEFAULT_VERSION, help="KernelPatch 发布版本号")
    parser.add_argument("--skip-ko", action="store_true", help="不拉取各 KMI 的可选 .ko 资产")
    parser.add_argument("--force", action="store_true", help="强制重新下载，覆盖已存在的二进制")
    args = parser.parse_args()

    try:
        major, minor, patch = parse_version(args.version)
    except ValueError as exc:
        print("参数错误：{}".format(exc), file=sys.stderr)
        return 2

    base = "https://github.com/{}/releases/download/{}".format(REPO, args.version)
    ASSETS.mkdir(parents=True, exist_ok=True)
    print("KernelPatch 版本：{}".format(args.version))
    print("资产目录：{}".format(ASSETS))

    try:
        skip = not args.force
        download("{}/kpimg-android".format(base), ASSETS / "kpimg", skip_existing=skip)
        download("{}/kptools-android".format(base), ASSETS / "kptools", skip_existing=skip)
        if not args.skip_ko:
            for kmi in KMI_LIST:
                download(
                    "{}/{}_kernelpatch.ko".format(base, kmi),
                    ASSETS / "{}_kernelpatch.ko".format(kmi),
                    optional=True, skip_existing=skip,
                )
    except Exception:
        print("内核二进制拉取失败，未生成 kpimg.version，也未改动 kp_version.h", file=sys.stderr)
        return 1

    # kptools 是 ELF 可执行，落到 APK 后由 KernelPatchBootPatcher 释放并 chmod
    (ASSETS / "kptools").chmod(0o755)

    lines = ["# KernelPatch {} / {}".format(args.version, REPO), "# sha256  文件名"]
    binary_names = {"kpimg", "kptools"}
    for p in sorted(ASSETS.iterdir()):
        if not p.is_file() or p.name.endswith(".tmp"):
            continue
        if p.name not in binary_names and not p.name.endswith("_kernelpatch.ko"):
            continue
        lines.append("{}  {}".format(sha256(p), p.name))
    (ASSETS / "kpimg.version").write_text("\n".join(lines) + "\n", encoding="utf-8")

    VERSION_HEADER.write_text(
        VERSION_HEADER_TEMPLATE.format(version=args.version, major=major, minor=minor, patch=patch),
        encoding="utf-8",
    )
    print("已同步 {}".format(VERSION_HEADER.relative_to(ROOT)))
    print("下一步：在设备上用 SuperKey 修补 boot/init_boot 并刷入，重启后验证 KPM 能力。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
