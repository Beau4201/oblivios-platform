#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Fails when arm64/libvault_core.so or x86_64/libvault_core.so is not the file that its section of SOURCE.md records: wrong
# hash, wrong size, wrong machine, or a library that needs anything but libc, libdl and libm. A change to a library must
# come with a change of SOURCE.md.
set -o errexit -o nounset -o pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

# The row `label` of the table in the section "## <arch>/libvault_core.so" of SOURCE.md.
row() {
  awk -v h="## $1/libvault_core.so" -v l="$2" '$0 == h {s = 1; next} /^## / {s = 0} s && index($0, "| " l " |") == 1 {print; exit}' "$HERE/SOURCE.md"
}

for arch in arm64 x86_64; do
  LIB="$HERE/$arch/libvault_core.so"
  [[ -f "$LIB" ]] || { echo "missing $LIB" >&2; exit 1; }
  want_hash="$(row "$arch" SHA-256 | sed -n 's/^| SHA-256 | `\([0-9a-f]\{64\}\)` |$/\1/p')"
  want_size="$(row "$arch" Size | sed -n 's/^| Size | \([0-9 ]*\) bytes |$/\1/p' | tr -d ' ')"
  [[ -n "$want_hash" && -n "$want_size" ]] || { echo "SOURCE.md has no SHA-256 or Size row for $arch" >&2; exit 1; }

  have_hash="$(sha256sum "$LIB" | cut -d' ' -f1)"
  have_size="$(stat -c %s "$LIB")"
  [[ "$have_hash" == "$want_hash" ]] || { echo "$arch: hash mismatch: file $have_hash, SOURCE.md $want_hash" >&2; exit 1; }
  [[ "$have_size" == "$want_size" ]] || { echo "$arch: size mismatch: file $have_size, SOURCE.md $want_size" >&2; exit 1; }

  if command -v readelf >/dev/null; then
    case "$arch" in arm64) machine="AArch64" ;; x86_64) machine="X86-64" ;; esac
    readelf -h "$LIB" | grep -q "Machine:.*$machine" || { echo "$arch: not a $machine ELF" >&2; exit 1; }
    needed="$(readelf -d "$LIB" | sed -n 's/.*(NEEDED).*Shared library: \[\(.*\)\]/\1/p' | sort | tr '\n' ' ')"
    [[ "$needed" == "libc.so libdl.so libm.so " ]] || { echo "$arch: NEEDED is '$needed'" >&2; exit 1; }
  fi
  echo "$arch/libvault_core.so matches SOURCE.md ($have_size bytes, ${have_hash:0:12}...)"
done
