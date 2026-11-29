#!/bin/sh
set -eu
cd "$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
./gradlew --console=plain archiveDesktop
printf '打包完成：%s/build/releases\n' "$PWD"
