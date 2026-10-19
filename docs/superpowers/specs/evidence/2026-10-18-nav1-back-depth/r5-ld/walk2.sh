#!/bin/bash
# r5-ld 焦点恢复走位（第 2 版）：每轮 logcat -c 起手，返回到首页为止，逐轮独立日志
export PATH="$PATH:/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools"
S=emulator-5554
cd "$(dirname "$0")"
PID=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')
DN=KEYCODE_DPAD_DOWN; UP=KEYCODE_DPAD_UP; LF=KEYCODE_DPAD_LEFT; RT=KEYCODE_DPAD_RIGHT
DUMP(){ MSYS2_ARG_CONV_EXCL='*' adb -s $S shell uiautomator dump /sdcard/wd.xml >/dev/null; MSYS_NO_PATHCONV=1 adb -s $S pull /sdcard/wd.xml "$1" >/dev/null 2>&1; }
ishome(){ [ "$(grep -c -E 'text="(继续观看|最新入库|全部影视|回到顶部)' "$1")" -gt 0 ]; }
to_home(){ local n=0; while [ $n -lt 5 ]; do DUMP frames/chk.xml; ishome frames/chk.xml && return 0; adb -s $S shell input keyevent KEYCODE_BACK >/dev/null; sleep 3; n=$((n+1)); done; return 1; }
focus_desc(){ perl -0777 -ne 'for $n (/<(?:node|FOCUS)\b[^>]*/g){ if($n=~/focused="true"/){ ($b)=$n=~/bounds="([^"]*)"/; ($c)=$n=~/content-desc="([^"]*)"/; ($t)=$n=~/text="([^"]*)"/; print "$b [$t|$c]"; } }' "$1"; }

round() {
  local tag="$1"; shift
  to_home || { echo "[$tag] 回首页失败"; return 1; }
  for i in $(seq 1 12); do adb -s $S shell input keyevent $UP >/dev/null; done
  sleep 2
  for k in "$@"; do adb -s $S shell input keyevent "$k" >/dev/null; sleep 1; done
  DUMP frames/${tag}_focus.xml
  local f; f=$(focus_desc frames/${tag}_focus.xml)
  adb -s $S logcat -c
  adb -s $S shell input keyevent KEYCODE_DPAD_CENTER >/dev/null; sleep 5
  DUMP frames/${tag}_detail.xml
  local d; d=$(focus_desc frames/${tag}_detail.xml)
  to_home
  sleep 3
  MSYS_NO_PATHCONV=1 adb -s $S exec-out screencap -p > "shots-${tag}_back.png"
  adb -s $S logcat -d 2>/dev/null | grep " $PID " | grep HomeFocus > "log-${tag}.txt"
  echo "[$tag] $(date '+%T') 焦点卡=$f | 进入后=$d | 日志$(grep -c . log-${tag}.txt)行"
  sed 's/^[0-9-]* [0-9:.]* *[0-9]* *[0-9]* //' log-${tag}.txt
}

round R1 $DN
round R2 $DN $DN
round R3 $DN $DN $RT
round R4 $DN $DN $DN
round R5 $DN $DN $DN $DN
round R6 $DN $DN $DN $DN $DN $DN
round R7 $DN $DN $DN $DN $DN $DN $DN $DN
round R8 $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN $DN
echo "walk2 end $(date '+%F %T') pid=$(adb -s $S shell pidof com.redtv.tv | tr -d '\r')"
