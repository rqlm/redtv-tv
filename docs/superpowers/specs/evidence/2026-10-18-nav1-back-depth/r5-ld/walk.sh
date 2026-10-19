#!/bin/bash
# r5-ld 焦点恢复走位：每次「进详情 -> 返回」触发一次 restore，逐段落盘日志
export PATH="$PATH:/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools"
S=emulator-5554
cd "$(dirname "$0")"
PID=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')
DN=KEYCODE_DPAD_DOWN
UP=KEYCODE_DPAD_UP
LF=KEYCODE_DPAD_LEFT
RT=KEYCODE_DPAD_RIGHT
echo "walk start pid=$PID $(date '+%F %T')"

top() { for i in 1 2 3 4 5 6 7 8 9 10; do adb -s $S shell input keyevent $UP >/dev/null; sleep 1; done; }

round() {
  local tag="$1"; shift
  echo "--- $tag $(date '+%F %T') keys=$*"
  for k in "$@"; do adb -s $S shell input keyevent "$k" >/dev/null; sleep 1; done
  adb -s $S shell input keyevent KEYCODE_DPAD_CENTER >/dev/null; sleep 4
  MSYS2_ARG_CONV_EXCL='*' adb -s $S shell uiautomator dump /sdcard/wd.xml >/dev/null
  MSYS_NO_PATHCONV=1 adb -s $S pull /sdcard/wd.xml "frames/${tag}_detail.xml" >/dev/null
  adb -s $S shell input keyevent KEYCODE_BACK >/dev/null; sleep 6
  MSYS_NO_PATHCONV=1 adb -s $S exec-out screencap -p > "shots-${tag}_back.png"
  adb -s $S logcat -d 2>/dev/null | grep " $PID " | grep HomeFocus > "log-${tag}.txt"
  echo "[$tag] $(grep -c . "log-${tag}.txt") HomeFocus 行(含历史)"
  tail -3 "log-${tag}.txt"
}

# A1/A2：最新入库栏（rail，latest-*）
round A1 $DN $RT $RT
round A2 $LF
top
# B1：继续观看栏（rail，resume-*）
round B1 $DN $DN $RT
top
# C1/C2/C3：网格卡（grid-*），逐层加深
round C1 $DN $DN $DN $DN
round C2 $DN $DN $DN $DN $DN $DN
round C3 $DN $DN $DN $DN $DN $DN $DN $DN
echo "walk end $(date '+%F %T') pid=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')"
