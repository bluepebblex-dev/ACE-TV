#!/bin/bash
#
# ACE TV 一键打包 / 签名 / 远程装机
#
#   ./deploy.sh build                 打包 + 签名（默认 universal 通用包），产物落 dist/
#   ./deploy.sh install 192.168.50.213:5555    装到设备（通用包通吃 + 自动绕过 TCL 校验器）
#   ./deploy.sh all 192.168.50.213:5555        打包 + 装机 + 启动
#   ./deploy.sh serve [port]          在局域网发布 dist/ 下载（默认 8000）
#
# 选项：
#   -a universal | arm64 | v7a | both   指定 ABI（默认 universal，一个包同时含 arm64+v7a，电视手机通吃）
#   -v 1.0.41                覆盖版本号（同时写回 app/build.gradle 的 versionCode/versionName）
#   -n                       install 后不自动启动 App
#
# 背景（2026-12-13 踩过的坑，脚本已全部内置兜底；12-14 起默认改 universal 通用包，省得区分电视/手机）：
#   1) 以前电视是 v7a、手机是 arm64 要打两个包按 ABI 选；现在默认 universal 一个包两种 .so 通吃
#      （Android 安装时自动挑匹配架构的 .so），仅当显式 -a arm64/v7a 时才打单架构包
#   2) adb install 流式传输在 TCL 电视上会 Broken pipe —— 一律 push + pm install
#   3) TCL 安装校验器（com.android.packageinstaller 的 StrategyService）会拦非认证包
#      —— 失败时临时 pm disable-user 该校验器宿主，装完立刻 pm enable 恢复（trap 保证）
#   4) 同包名换签名会被拒 INSTALL_FAILED_VERIFICATION_FAILURE
#      —— 最后一级降级：pm uninstall -k（保留 App 数据）后全新安装

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_ID="com.yiwan.tv"
MAIN_ACTIVITY="$APP_ID/com.github.tvbox.osc.ui.activity.HomeActivity"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$SDK/platform-tools/adb"
APKSIGNER="$SDK/build-tools/34.0.0/apksigner"
KS="$HOME/.android/debug.keystore"
KS_PASS="android"
KS_ALIAS="androiddebugkey"
KS_KEYPASS="android"
OUT_DIR="$ROOT/dist"
VERIFIER_HOST="com.android.packageinstaller"

ABI="universal"
NEW_VER=""
NO_START=0
SERIAL=""
verifier_disabled=0

# ---------- 日志 ----------
c_ok()   { printf '\033[32m%s\033[0m\n' "  ✓ $*"; }
c_err()  { printf '\033[31m%s\033[0m\n' "  ✗ $*"; }
c_info() { printf '\033[36m%s\033[0m\n' "→ $*"; }
c_warn() { printf '\033[33m%s\033[0m\n' "  ! $*"; }

# ---------- 恢复校验器（无论如何都保证执行） ----------
restore_verifier() {
  if [ "$verifier_disabled" = "1" ] && [ -n "$SERIAL" ]; then
    if "$ADB" -s "$SERIAL" shell "pm enable --user 0 $VERIFIER_HOST" >/dev/null 2>&1; then
      c_ok "已恢复 ${VERIFIER_HOST}（系统校验器回到启用状态）"
    else
      c_err "恢复 $VERIFIER_HOST 失败！请在电视上执行：adb shell pm enable --user 0 $VERIFIER_HOST"
    fi
    verifier_disabled=0
  fi
}
trap restore_verifier EXIT INT TERM

version_name() {
  grep -m1 'def appVersionName' "$ROOT/app/build.gradle" | grep -oE '"[0-9][0-9.]*"' | tr -d '"'
}

# ---------- 版本号俯写 ----------
bump_version() {
  local v="$1" code
  code="${v##*.}"
  case "$code" in ''|*[!0-9]*) c_err "版本号必须形如 1.0.41"; exit 1 ;; esac
  /usr/bin/sed -i '' -E "s/^def appVersionCode = [0-9]+/def appVersionCode = $code/" "$ROOT/app/build.gradle"
  /usr/bin/sed -i '' -E "s/^def appVersionName = \"[^\"]*\"/def appVersionName = \"$v\"/" "$ROOT/app/build.gradle"
  c_ok "版本号 -> $v (code $code)"
}

# ---------- 签名 ----------
sign_one() {
  local src="$1" dst="$2"
  if [ ! -f "$src" ]; then c_err "找不到产物: $src"; return 1; fi
  cp -f "$src" "$dst"
  rm -f "$dst.idsig"
  if ! "$APKSIGNER" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --ks-key-alias "$KS_ALIAS" \
        --key-pass "pass:$KS_KEYPASS" --out "$dst" "$dst" >/dev/null 2>&1; then
    c_err "签名失败: $dst"; return 1
  fi
  "$APKSIGNER" verify "$dst" >/dev/null 2>&1 || { c_err "验签失败: $dst"; return 1; }
  rm -f "$dst.idsig" "$src.idsig"
  c_ok "$(basename "$dst")  $(du -h "$dst" | cut -f1 | tr -d ' ')  签名校验通过"
}

# ---------- 打包 ----------
do_build() {
  [ -f "$KS" ] || { c_err "缺少 debug keystore: $KS"; exit 1; }
  [ -x "$APKSIGNER" ] || { c_err "缺少 apksigner: $APKSIGNER"; exit 1; }

  local ver tasks=""
  ver="$(version_name)"
  case "$ABI" in
    universal) tasks="assembleUniversalGenericNormalRelease" ;;
    arm64)     tasks="assembleArm64GenericNormalRelease" ;;
    v7a)       tasks="assembleArmeabiGenericNormalRelease" ;;
    both)      tasks="assembleArm64GenericNormalRelease assembleArmeabiGenericNormalRelease" ;;
    *) c_err "-a 只能是 universal|arm64|v7a|both"; exit 1 ;;
  esac

  c_info "打包 v${ver}（${ABI}）…"
  ( cd "$ROOT" && JAVA_HOME="$(/usr/libexec/java_home -v 17)" ./gradlew $tasks \
      -PallowUnsigned -Dorg.gradle.jvmargs=-Xmx4g --no-daemon > /tmp/ace_build.log 2>&1 )
  if [ $? -ne 0 ]; then
    c_err "构建失败，错误摘要："
    grep -A4 "error:" /tmp/ace_build.log | head -40
    tail -5 /tmp/ace_build.log
    exit 1
  fi
  c_ok "构建完成"

  mkdir -p "$OUT_DIR"
  local ok=0
  case "$ABI" in
    universal)
      local u
      u="$(ls -t "$ROOT"/app/build/outputs/apk/universalGenericNormal/release/*.apk 2>/dev/null | head -1)"
      sign_one "$u" "$OUT_DIR/ACE-TV-v$ver-universal.apk" && ok=1
      ;;
  esac
  case "$ABI" in
    arm64|both)
      local a
      a="$(ls -t "$ROOT"/app/build/outputs/apk/arm64GenericNormal/release/*.apk 2>/dev/null | head -1)"
      sign_one "$a" "$OUT_DIR/ACE-TV-v$ver-arm64.apk" && ok=1
      ;;
  esac
  case "$ABI" in
    v7a|both)
      local b
      b="$(ls -t "$ROOT"/app/build/outputs/apk/armeabiGenericNormal/release/*.apk 2>/dev/null | head -1)"
      sign_one "$b" "$OUT_DIR/ACE-TV-v$ver-armeabi-v7a.apk" && ok=1
      ;;
  esac
  [ "$ok" = "1" ] || { c_err "没有任何产物被签出"; exit 1; }
  echo
  ls -lh "$OUT_DIR"/ACE-TV-v"$ver"*.apk 2>/dev/null | awk '{print "  " $NF "  " $5}'
}

# ---------- 设备准备 ----------
ensure_device() {
  local target="$1"
  local addr="$target"
  case "$addr" in *:*) ;; *) addr="$target:5555" ;; esac

  c_info "连接 $addr …"
  "$ADB" connect "$addr" >/dev/null 2>&1
  SERIAL="$addr"

  local i
  for i in $(seq 1 20); do
    if [ "$("$ADB" devices | grep -c "^$addr[[:space:]]*device$")" = "1" ]; then break; fi
    sleep 1
  done
  if [ "$("$ADB" devices | grep -c "^$addr[[:space:]]*device$")" != "1" ]; then
    c_err "设备不在线：$addr"; "$ADB" devices; exit 1
  fi
  c_ok "设备在线"

  # 等系统真正起来（TCL 电视刚开机时 package 服务会没就绪，报 Can't find service: package）
  for i in $(seq 1 30); do
    if "$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' | grep -q '^1$'; then
      c_ok "系统已就绪"; return 0
    fi
    c_warn "等待系统启动完成…（$i/30）"
    sleep 2
  done
  c_err "系统长时间未就绪，建议电视彻底重启后再试"
  exit 1
}

pick_apk() {
  local ver abilist
  ver="$(version_name)"
  # 通用包优先：一个 APK 含 arm64+v7a 两种 .so，电视/手机通吃，不用再按设备 ABI 选（兼容旧的单架构包）
  if [ -f "$OUT_DIR/ACE-TV-v$ver-universal.apk" ]; then
    echo "universal"
    return
  fi
  abilist="$("$ADB" -s "$SERIAL" shell getprop ro.product.cpu.abilist 2>/dev/null | tr -d '\r')"
  printf '  ABI 列表: %s\n' "${abilist:-未知}" >&2
  if printf '%s' "$abilist" | grep -q 'arm64-v8a' && [ -f "$OUT_DIR/ACE-TV-v$ver-arm64.apk" ] \
     && [ "$ABI" != "v7a" ]; then
    echo "arm64"
  else
    echo "v7a"
  fi
}

# ---------- 安装（三级降级） ----------
pm_try() {  # $1 = 电视上的 apk 路径；成功返回 0
  local out
  out="$("$ADB" -s "$SERIAL" shell "pm install -r $1" 2>&1 | tr -d '\r')"
  printf '  %s\n' "$(printf '%s' "$out" | grep -E 'Success|Failure|Error|Exception' | head -3)"
  printf '%s' "$out" | grep -q 'Success'
}

do_install() {
  local target="${1:-}"
  if [ -z "$target" ]; then
    if [ -n "$("$ADB" devices | awk 'NR>1 && $2=="device"{print $1}' | head -1)" ]; then
      SERIAL="$("$ADB" devices | awk 'NR>1 && $2=="device"{print $1}' | head -1)"
      c_info "未指定地址，使用已连接设备 $SERIAL"
    else
      c_err "用法: ./deploy.sh install <ip[:port]>"; exit 1
    fi
  else
    ensure_device "$target"
  fi

  local abi apk remote size
  abi="$(pick_apk)"
  local ver; ver="$(version_name)"

  case "$abi" in
    universal) apk="$OUT_DIR/ACE-TV-v$ver-universal.apk" ;;
    arm64)     apk="$OUT_DIR/ACE-TV-v$ver-arm64.apk" ;;
    *)         apk="$OUT_DIR/ACE-TV-v$ver-armeabi-v7a.apk" ;;
  esac
  [ -f "$apk" ] || { c_err "找不到 ${apk}，先跑 ./deploy.sh build"; exit 1; }
  size="$(stat -f%z "$apk")"

  c_info "推送 $(basename "$apk")（${abi}）到电视…"
  remote="/data/local/tmp/ace_deploy.apk"
  if ! "$ADB" -s "$SERIAL" push "$apk" "$remote"; then
    c_err "push 失败"; exit 1
  fi
  c_ok "文件已落到 ${remote}（传输与安装解耦，不会因会话抖动白传）"

  c_info "第 1 次尝试：直接 pm install"
  if pm_try "$remote"; then
    install_ok=1
  else
    c_warn "被拦。判断为 TCL 安装校验器（StrategyService）拦截，临时禁用后重试…"
    "$ADB" -s "$SERIAL" shell "pm disable-user --user 0 $VERIFIER_HOST" >/dev/null 2>&1 \
      && verifier_disabled=1 && c_ok "已临时禁用 $VERIFIER_HOST"
    sleep 1

    c_info "第 2 次尝试：校验器禁用状态下安装"
    if pm_try "$remote"; then
      install_ok=1
    else
      c_warn "仍失败。判断为同包名换签名，保留数据卸载旧版后全新安装…"
      "$ADB" -s "$SERIAL" shell "pm uninstall -k $APP_ID" 2>&1 | tr -d '\r' | sed 's/^/  /'
      sleep 1
      c_info "第 3 次尝试：全新安装"
      if pm_try "$remote"; then install_ok=1; else install_ok=0; fi
    fi
    restore_verifier
  fi

  "$ADB" -s "$SERIAL" shell "rm -f $remote" >/dev/null 2>&1

  if [ "${install_ok:-0}" != "1" ]; then
    c_err "安装失败。请把上方 Failure 原文发我。"
    exit 1
  fi
  c_ok "安装成功"

  local vcode
  vcode="$("$ADB" -s "$SERIAL" shell "dumpsys package $APP_ID 2>/dev/null | grep -m1 versionName" 2>/dev/null | tr -d '\r' | tr -s ' ' | cut -d'=' -f2)"
  c_ok "电视上的版本: ${vcode:-未知}"

  if [ "$NO_START" = "0" ]; then
    "$ADB" -s "$SERIAL" shell "input keyevent KEYCODE_WAKEUP" >/dev/null 2>&1
    "$ADB" -s "$SERIAL" shell "am start -n $MAIN_ACTIVITY" 2>&1 | tr -d '\r' | sed 's/^/  /'
    sleep 3
    if [ -n "$("$ADB" -s "$SERIAL" shell "pidof $APP_ID" 2>/dev/null | tr -d '\r')" ]; then
      c_ok "App 已启动（进程存活）"
    else
      c_warn "App 进程未见，可能启动慢或被屏保挡住，电视上手动点一下图标即可"
    fi
  fi
}

# ---------- 下载服务 ----------
do_serve() {
  local port="${1:-8000}" ip
  ip="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null)"
  mkdir -p "$OUT_DIR"
  echo
  echo "下载服务: http://${ip:-<本机IP>}:$port/"
  ls "$OUT_DIR"/*.apk 2>/dev/null | xargs -n1 basename 2>/dev/null | sed "s|^|  http://${ip:-<本机IP>}:$port/|"
  echo
  exec python3 -m http.server "$port" --bind 0.0.0.0 --directory "$OUT_DIR"
}

# ---------- 参数解析 ----------
while [ $# -gt 0 ]; do
  case "$1" in
    -a) ABI="${2:-both}"; shift 2 ;;
    -v) NEW_VER="${2:-}"; shift 2 ;;
    -n) NO_START=1; shift ;;
    build|install|all|serve) CMD="$1"; shift ;;
    *) ARG1="${1:-}"; shift ;;
  esac
done

[ -n "${NEW_VER:-}" ] && bump_version "$NEW_VER"

case "${CMD:-}" in
  build)   do_build ;;
  install) do_install "${ARG1:-}" ;;
  all)     do_build && do_install "${ARG1:-}" ;;
  serve)   do_serve "${ARG1:-8000}" ;;
  *) /usr/bin/sed -n '2,32p' "$0" | /usr/bin/sed 's/^# \{0,1\}//' | /usr/bin/sed '/^set /,$d' ;;
esac
