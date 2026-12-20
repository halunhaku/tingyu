#!/usr/bin/env bash
# 校验桌面端版本号在三个位置保持一致：
#   1. client/mygo.json 的 version
#   2. client/internal/ui/model/state.go 的 Version 常量
#   3. pkgbuild/PKGBUILD 的 pkgver
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

mygo_ver="$(sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' \
	"$root/client/mygo.json" | head -n 1)"
state_ver="$(sed -n 's/^[[:space:]]*const[[:space:]]\+Version[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' \
	"$root/client/internal/ui/model/state.go" | head -n 1)"
pkg_ver="$(sed -n 's/^pkgver=//p' "$root/pkgbuild/PKGBUILD" | head -n 1)"
pkg_ver="${pkg_ver%\"}"
pkg_ver="${pkg_ver#\"}"
pkg_ver="${pkg_ver%\'}"
pkg_ver="${pkg_ver#\'}"

if [ -z "$mygo_ver" ] || [ -z "$state_ver" ] || [ -z "$pkg_ver" ]; then
	echo "VERSION CHECK FAILED: could not read version from one of the sources" >&2
	echo "  client/mygo.json:                    '${mygo_ver}'" >&2
	echo "  client/internal/ui/model/state.go:   '${state_ver}'" >&2
	echo "  pkgbuild/PKGBUILD:                   '${pkg_ver}'" >&2
	exit 1
fi

if [ "$mygo_ver" != "$state_ver" ] || [ "$mygo_ver" != "$pkg_ver" ]; then
	echo "VERSION CHECK FAILED: desktop versions disagree" >&2
	echo "  client/mygo.json:                  $mygo_ver" >&2
	echo "  client/internal/ui/model/state.go: $state_ver" >&2
	echo "  pkgbuild/PKGBUILD:                 $pkg_ver" >&2
	exit 1
fi

echo "VERSION CHECK OK: $mygo_ver"
