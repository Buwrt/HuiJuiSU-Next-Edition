#!/bin/sh
set -eu
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
repo_dir=$(CDPATH= cd -- "$script_dir/../../../.." && pwd)
compiler=${HUI_ROOT_CC:-aarch64-linux-gnu-gcc}
output=${1:-"$repo_dir/work/hui-root-qemu-20261128/hui-root-helper"}
command -v "$compiler" >/dev/null
mkdir -p -- "$(dirname -- "$output")"
"$compiler" -std=c11 -O2 -Wall -Wextra -Werror -Wformat=2 -Wconversion -Wshadow \
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 -static -Wl,-z,noexecstack,-z,relro,-z,now \
    "$script_dir/hui_root_client.c" "$script_dir/hui_root_helper.c" -o "$output"
file -- "$output"
