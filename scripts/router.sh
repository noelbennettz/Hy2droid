#!/usr/bin/env bash
#
# Manage the split-routing router (`app/src/main/jniLibs/*/libhy2router.so`).
#
#   scripts/router.sh build [abi]     cross-compile all four ABIs (or one) from the current router/lists
#   scripts/router.sh verify          check the committed binaries and their manifest
#   scripts/router.sh sha256          print the manifest for the current binaries
#   scripts/router.sh info            sizes and LOAD alignment of each binary
#
# The source lives in `router/` (Go, standard library only). The binaries are
# committed with a SHA-256 manifest, like libtun2socks.so: a normal Gradle build
# needs no Go toolchain.
#
# x86_64 is linked through the NDK clang with an explicit 16 KB page size.
# Go's internal linker emits 4 KB LOAD alignment for amd64, which Android 15+
# rejects on 16 KB-page devices. The external link needs -lpthread, which
# bionic folds into libc, so an empty archive satisfies the flag.
#
# Env:
#   ANDROID_NDK_HOME (or ANDROID_NDK_ROOT)   NDK root for the x86_64 link
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/router"
LIBDIR="$ROOT/app/src/main/jniLibs"
MANIFEST="$ROOT/native/router/SHA256SUMS"
ABIS=(arm64-v8a armeabi-v7a x86_64 x86)
TMP=""
trap 'rm -rf "${TMP:-}"' EXIT

die() { echo "router: $*" >&2; exit 1; }

ndk_root() {
  local ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  if [ -n "$ndk" ]; then
    [ -d "$ndk" ] || die "NDK directory not found: $ndk"
    printf '%s\n' "$ndk"
    return
  fi
  local sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
  for candidate in "$ROOT"/../../tools/android-ndk-* "$sdk"/ndk/* "$HOME"/Android/Sdk/ndk/*; do
    if [ -d "$candidate" ] && find "$candidate/toolchains/llvm/prebuilt" -path '*/bin/x86_64-linux-android30-clang' 2>/dev/null | grep -q .; then
      printf '%s\n' "$candidate"
      return
    fi
  done
  die "no NDK found (set ANDROID_NDK_HOME; needed for the x86_64 external link)"
}

build_one() {
  local abi="$1" out="$LIBDIR/$1/libhy2router.so"
  mkdir -p "$LIBDIR/$abi"
  case "$abi" in
    arm64-v8a)
      ( cd "$SRC" && CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build \
          -trimpath -buildvcs=false -ldflags "-s -w" -o "$out" . )
      ;;
    armeabi-v7a)
      ( cd "$SRC" && CGO_ENABLED=0 GOOS=linux GOARCH=arm GOARM=7 go build \
          -trimpath -buildvcs=false -ldflags "-s -w" -o "$out" . )
      ;;
    x86)
      ( cd "$SRC" && CGO_ENABLED=0 GOOS=linux GOARCH=386 go build \
          -trimpath -buildvcs=false -ldflags "-s -w" -o "$out" . )
      ;;
    x86_64)
      local ndk cc stub
      ndk="$(ndk_root)"
      cc="$(find "$ndk/toolchains/llvm/prebuilt" -path '*/bin/x86_64-linux-android30-clang' | head -n1)"
      [ -x "$cc" ] || die "x86_64-linux-android30-clang not found in $ndk"
      local ar
      ar="$(find "$ndk/toolchains/llvm/prebuilt" -path '*/bin/llvm-ar' | head -n1)"
      [ -x "$ar" ] || die "llvm-ar not found in $ndk"
      TMP="$(mktemp -d)"
      stub="$TMP/stub"
      mkdir -p "$stub"
      "$ar" rcs "$stub/libpthread.a"
      ( cd "$SRC" && CGO_ENABLED=1 CC="$cc" CGO_LDFLAGS="-L$stub" GOOS=linux GOARCH=amd64 \
          go build -trimpath -buildvcs=false -tags netgo \
          -ldflags "-s -w -buildid= -linkmode=external -extldflags=-Wl,-z,max-page-size=16384" \
          -o "$out" . )
      rm -rf "$TMP"
      TMP=""
      ;;
    *) die "unknown ABI: $abi" ;;
  esac
  chmod 0755 "$out"
  printf 'built %-12s %s bytes\n' "$abi" "$(stat -c %s "$out")"
}

cmd_build() {
  local only="${1:-}"
  if [ -n "$only" ]; then
    case " ${ABIS[*]} " in *" $only "*) ;; *) die "unknown ABI: $only" ;; esac
    build_one "$only"
    return
  fi
  for abi in "${ABIS[@]}"; do
    build_one "$abi"
  done
}

align_of() {
  readelf -lW "$1" | awk '$1 == "LOAD" {print $NF}' | sort -u | head -n1
}

cmd_verify() {
  [ -f "$MANIFEST" ] || die "missing $MANIFEST; regenerate with: scripts/router.sh sha256 > native/router/SHA256SUMS"
  ( cd "$ROOT" && sha256sum --quiet -c "$MANIFEST" ) || die "committed libraries do not match $MANIFEST"
  [ "$(wc -l < "$MANIFEST")" -eq "${#ABIS[@]}" ] || die "$MANIFEST should list ${#ABIS[@]} binaries"
  for abi in "${ABIS[@]}"; do
    local so="$LIBDIR/$abi/libhy2router.so"
    [ -s "$so" ] || die "missing $so"
    grep -q "app/src/main/jniLibs/$abi/libhy2router.so\$" "$MANIFEST" || die "manifest has no entry for $abi"
    local align
    align="$(align_of "$so")"
    case "$abi" in
      arm64-v8a|x86_64)
        case "$align" in
          0x4000|0x10000) ;;
          *) die "$so LOAD segments aligned to $align, need at least 0x4000 (16 KB pages)" ;;
        esac
        ;;
    esac
    echo "ok $abi size=$(stat -c %s "$so") align=$align"
  done
}

cmd_sha256() {
  ( cd "$ROOT" && for abi in "${ABIS[@]}"; do
      sha256sum "app/src/main/jniLibs/$abi/libhy2router.so"
    done )
}

cmd_info() {
  for abi in "${ABIS[@]}"; do
    local so="$LIBDIR/$abi/libhy2router.so"
    [ -f "$so" ] || { echo "$abi missing"; continue; }
    printf '%-12s size=%-9s align=%s\n' "$abi" "$(stat -c %s "$so")" "$(align_of "$so")"
  done
}

case "${1:-}" in
  build) cmd_build "${2:-}" ;;
  verify) cmd_verify ;;
  sha256) cmd_sha256 ;;
  info) cmd_info ;;
  *)
    sed -n '3,18p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
