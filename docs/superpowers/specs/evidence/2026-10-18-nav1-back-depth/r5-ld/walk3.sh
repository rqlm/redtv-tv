#!/bin/bash
# r5-ld 焦点恢复走位（第 3 批）：深滚位 + 横向栏混合，专找 NeverComposed
export PATH="$PATH:/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools"
S=emulator-5554
cd "$(dirname "$0")"
PID=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')
DN=KEYCODE_DPAD_DOWN; UP=KEYCODE_DPAD_UP; LF=KEYCODE_DPAD_LEFT; RT=KEYCODE_DPAD_RIGHT
DUMP(){ MSYS2_ARG_CONV_EXCL='*' adb -s $S shell uiautomator dump /sdcard/wd.xml >/dev/null; MSYS_NO_PATHCONV=1 adb -s $S pull /sdcard/wd.xml "$1" >/dev/null 2>&1; }
ishome(){ [ "$(grep -c -E 'text="(继续观看|最新入库|全部影视|回到顶部)' "$1")" -gt 0 ]; }
to_home(){ local n=0; while [ $n -lt 5 ]; do DUMP frames/chk.xml; ishome frames/chk.xml && return 0; adb -s $S shell input keyevent KEYCODE_BACK >/dev/null; sleep 3; n=$((n+1)); done; return 1; }

round() {
  local tag="$1"; shift
  to_home || { echo "[$tag] 回首页失败"; return 1; }
  for i in $(seq 1 15); do adb -s $S shell input keyevent $UP >/dev/null; done
  sleep 2
  for k in "$@"; do adb -s $S shell input keyevent "$k" >/dev/null; done
  sleep 3
  adb -s $S logcat -c
  adb -s $S shell input keyevent KEYCODE_DPAD_CENTER >/dev/null; sleep 5
  to_home
  sleep 3
  MSYS_NO_PATHCONV=1 adb -s $S exec-out screencap -p > "shots-${tag}_back.png"
  adb -s $S logcat -d 2>/dev/null | grep " $PID " | grep HomeFocus > "log-${tag}.txt"
  echo "[$tag] $(date '+%T') 按键数=$# 日志$(grep -c . log-${tag}.txt)行"
  sed 's/^[0-9-]* [0-9:.]* *[0-9]* *[0-9]* //' log-${tag}.txt
}

round S1 $DN $DN $DN $DN $DN $DN $DN $DN
round S2 $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN
round S3 $(for i in $(seq 1 30); do echo $DN; done)
round S4 $(for i in $(seq 1 50); do echo $DN; done)
round S5 $(for i in $(seq 1 80); do echo $DN; done) $RT
round S6 $(for i in $(seq 1 120); do echo $DN; done)
echo "walk3 end $(date '+%F %T') pid=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')"
