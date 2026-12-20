#!/usr/bin/env bash
# 交叉编译 tingyu-server（无头服务端，供 iStoreOS / Linux 软路由使用）。
#
# 用法：
#   ./scripts/server-build.sh [linux-amd64|linux-arm64|all]
#
# 默认目标 linux-amd64（iStoreOS N150 为 x86_64）。
# 产物输出到 client/build/server/，并生成 SHA256SUMS。
# 可用环境变量：
#   TINGYU_VERSION   覆盖注入的 main.version（默认取 git describe）
#   TINGYU_TOOLS     指定工具目录（优先使用其中的 go，对齐 linux-build.sh）
set -euo pipefail

cd "$(dirname "$0")/.."

usage() {
	cat <<'EOF'
用法：server-build.sh [linux-amd64|linux-arm64|all]

  linux-amd64   构建 x86_64 版本（默认，对应 iStoreOS / Intel N150）
  linux-arm64   构建 arm64 版本
  all           依次构建上述两个版本
EOF
}

target="linux-amd64"
if [ $# -gt 1 ]; then
	usage >&2
	exit 2
fi
if [ $# -eq 1 ]; then
	case "$1" in
	-h|--help)
		usage
		exit 0
		;;
	linux-amd64|linux-arm64|all)
		target="$1"
		;;
	*)
		echo "未知构建目标：$1" >&2
		usage >&2
		exit 2
		;;
	esac
fi

# Go 工具链：优先 TINGYU_TOOLS，其次系统 go（版本需满足 go.mod）。
tools_dir="${TINGYU_TOOLS:-${XDG_DATA_HOME:-$HOME/.local/share}/tingyu-tools}"
go_bin=""
if [ -x "$tools_dir/go/bin/go" ]; then
	go_bin="$tools_dir/go/bin/go"
elif command -v go >/dev/null 2>&1; then
	go_bin="$(command -v go)"
fi
if [ -z "$go_bin" ]; then
	echo "没有找到 Go。先运行 ./scripts/linux-setup.sh，或用 TINGYU_TOOLS 指定工具目录。" >&2
	exit 1
fi

# 版本号：显式 TINGYU_VERSION 优先，其次 git describe，最后回退到 dev。
version="${TINGYU_VERSION:-}"
if [ -z "$version" ]; then
	if command -v git >/dev/null 2>&1 && git -C .. rev-parse --git-dir >/dev/null 2>&1; then
		version="$(git -C .. describe --tags --match 'server-v*' --always --dirty 2>/dev/null || true)"
	fi
fi
if [ -z "$version" ]; then
	version="dev"
fi

ldflags="-s -w -X main.version=${version}"
mkdir -p build/server

built_files=()

build_one() {
	local arch="$1"
	local goarch="$2"
	local output="build/server/tingyu-server-linux-${arch}"
	echo "构建 ${output}（linux/${goarch}，版本 ${version}）"
	CGO_ENABLED=0 GOOS=linux GOARCH="$goarch" "$go_bin" build \
		-tags tingyu_headless \
		-trimpath \
		-ldflags="$ldflags" \
		-o "$output" \
		./cmd/tingyu-server
	built_files+=("tingyu-server-linux-${arch}")
}

case "$target" in
linux-amd64)
	build_one amd64 amd64
	;;
linux-arm64)
	build_one arm64 arm64
	;;
all)
	build_one amd64 amd64
	build_one arm64 arm64
	;;
esac

(
	cd build/server
	sha256sum "${built_files[@]}" > SHA256SUMS
)

echo "构建完成：$(pwd)/build/server"
printf '  %s\n' "${built_files[@]}"
echo "校验文件：$(pwd)/build/server/SHA256SUMS"
cat build/server/SHA256SUMS
