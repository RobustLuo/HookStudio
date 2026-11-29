#!/bin/zsh
set -euo pipefail
cd "${0:A:h}"
./gradlew --console=plain archiveDesktop
echo "打包完成：$PWD/build/releases"
if [[ "${1:-}" == "--install" ]]; then
  destination="$HOME/Applications/HookStudio.app"
  mkdir -p "$HOME/Applications"
  if pgrep -f "$destination/Contents/MacOS/HookStudio" >/dev/null; then
    echo "请先退出正在运行的 HookStudio，再执行 --install。" >&2
    exit 1
  fi
  rm -rf "$destination"
  ditto build/desktop/HookStudio.app "$destination"
  if [[ ! -e "$HOME/Desktop/HookStudio.app" || -L "$HOME/Desktop/HookStudio.app" ]]; then
    ln -sfn "$destination" "$HOME/Desktop/HookStudio.app"
  fi
  open "$destination"
fi
