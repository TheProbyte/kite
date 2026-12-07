#!/usr/bin/env bash
# Opens each screen of a debug build over made-up tabs, favorites and pages on an emulator and saves a screenshot.
# Usage: screens.sh <debug.apk> <out dir>
set -u
A="$ANDROID_HOME/platform-tools/adb"
P=com.theprobyte.browser
APK="$1"; OUT="$2"
mkdir -p "$OUT"
"$A" install -r "$APK"
for k in window_animation_scale transition_animation_scale animator_duration_scale; do "$A" shell settings put global "$k" 0; done
"$A" shell svc power stayon true
"$A" shell settings put system screen_off_timeout 2147483647
"$A" shell settings put secure lockscreen.disabled 1 || true
"$A" shell locksettings set-disabled true || true
wake() {
  "$A" shell input keyevent KEYCODE_WAKEUP || true
  "$A" shell wm dismiss-keyguard || true
  "$A" shell input keyevent 82 || true
}
wake
"$A" logcat -c
# The log as it happens (kept even if the emulator dies part way).
"$A" logcat -v time > "$OUT/live.txt" 2>&1 &

# The emulator gone (it sometimes dies): say where, and stop rather than wait for it forever.
alive() {
  if [ "$(timeout 15 "$A" get-state 2>/dev/null)" != "device" ]; then
    echo "::error::The emulator stopped answering before $1."
    tail -60 "$OUT/live.txt"
    exit 1
  fi
}

snap() { timeout 30 "$A" exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }

shot() {
  alive "$1"
  wake
  timeout 30 "$A" shell am start -n $P/.MainActivity --es shot "$1" > /dev/null
  # 6 s: a page takes its tab's picture a moment after it loads, and a screenshot taken at the same moment
  # stopped the emulator (three runs in a row at 4 s, never at 6).
  sleep "${2:-6}"
  snap "$1"
}

# What went wrong, if anything did, and how smooth the frames were.
crashes() {
  "$A" logcat -d -b crash > "$OUT/crashes.txt" || true
  "$A" logcat -d | grep -E "AndroidRuntime|FATAL|$P|Kite|chromium" | tail -300 > "$OUT/log.txt" || true
  "$A" shell run-as $P cat files/crash.txt >> "$OUT/crashes.txt" 2>/dev/null || true
  "$A" shell run-as $P cat /data/user_de/0/$P/files/crash.txt >> "$OUT/crashes.txt" 2>/dev/null || true
  "$A" shell dumpsys gfxinfo $P > "$OUT/frames.txt" 2>/dev/null || true
  cat "$OUT/crashes.txt"
  grep -E "Total frames rendered|Janky frames|percentile" "$OUT/frames.txt" | head -8
}
start() { wake; timeout 30 "$A" shell am start -n $P/.MainActivity --es shot "$1" > /dev/null; sleep "${2:-3}"; }

# A page pulled down with a real swipe (everything lower, nearer the thumb).
low_shot() {
  start "$1" 4
  "$A" shell input swipe 540 520 540 1500 450
  sleep 2
  snap "${1}_low"
}

# The first open names a shot too: the hooks switch to the plain fade, and the emulator's software graphics
# die on the eased one (it did, three runs in a row, on a plain first open).
"$A" shell am start -n $P/.MainActivity --es shot first > /dev/null
sleep 6

# Only the screens asked for (SHOTS="home ring"), each given the longest wait any needs.
if [ -n "${SHOTS:-}" ]; then
  for s in $SHOTS; do
    case "$s" in
      *_low) low_shot "${s%_low}" ;;
      *) shot "$s" 6 ;;
    esac
  done
  crashes
  exit 0
fi
for s in first newtab page page_reading page_dark menu link_menu reader this_site peek hide_pick pull private_tab carry_on address address_typed tabs tabs_big tabs_rising tabs_pulling tabs_pile tabs_zooming tabs_grid tidy tabs_private favorites history settings settings_find settings_search settings_privacy settings_pages settings_look settings_feel settings_updates settings_help; do
  shot "$s"
done
low_shot settings
for s in ${EXTRA_SHOTS:-}; do shot "$s"; done
crashes
