#!/usr/bin/env bash
set -euo pipefail
pkg=com.s23hype.iosvolume.a11y
activity=com.s23hype.iosvolume.LiteSettingsActivity
out=/tmp/iosvolume-smoke
mkdir -p "$out"
collect() {
  adb logcat -d -s AndroidRuntime:E iOSVolumeLite:I > "$out/logcat.txt" || true
  adb shell dumpsys activity activities > "$out/activities.txt" || true
  adb shell uiautomator dump /sdcard/iosvolume-smoke.xml > "$out/dump.txt" 2>&1 || true
  adb pull /sdcard/iosvolume-smoke.xml "$out/ui.xml" >/dev/null 2>&1 || true
  adb exec-out screencap -p > "$out/screen.png" || true
  cat "$out/logcat.txt"
  if [ -f "$out/ui.xml" ]; then cat "$out/ui.xml"; fi
}
trap collect EXIT
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell input keyevent 82
adb shell am force-stop "$pkg"
adb logcat -c
adb shell am start -W -n "$pkg/$activity" | tee "$out/launch.txt"
for attempt in $(seq 1 8); do
  sleep 2
  adb shell uiautomator dump /sdcard/iosvolume-smoke.xml > "$out/dump.txt" 2>&1 || continue
  adb pull /sdcard/iosvolume-smoke.xml "$out/ui.xml" >/dev/null 2>&1 || continue
  adb logcat -d -s AndroidRuntime:E iOSVolumeLite:I > "$out/logcat.txt"
  if grep -Eq 'Dashboard failed|FATAL EXCEPTION' "$out/logcat.txt"; then exit 1; fi
  if grep -q 'Choose your phone brand' "$out/ui.xml" && grep -q 'Confirm brand' "$out/ui.xml" && grep -q "$pkg" "$out/ui.xml" && adb shell pidof "$pkg"; then
    echo "Onboarding startup passed"
    exit 0
  fi
done
echo "Dashboard not visible; see diagnostics"
exit 1
