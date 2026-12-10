#!/usr/bin/env bash
set -euo pipefail
pkg=com.s23hype.iosvolume.a11y
activity=com.s23hype.iosvolume.LiteSettingsActivity
out=/tmp/iosvolume-smoke
mkdir -p "$out"
collect() {
  adb logcat -d -s AndroidRuntime:E iOSVolumeLite:I iOSVolumeA11y:D iOSVolume:E > "$out/logcat.txt" || true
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
    # This is a disposable CI emulator, not a user device.
    component="$pkg/com.s23hype.iosvolume.VolumeHudService"
    adb shell settings put secure enabled_accessibility_services "$component"
    adb shell settings put secure accessibility_enabled 1
    for tick in $(seq 1 12); do
      adb logcat -d -s iOSVolumeA11y:I > "$out/service.txt"
      if grep -q 'Accessibility service ready' "$out/service.txt"; then break; fi
      sleep 1
    done
    grep -q 'Accessibility service ready' "$out/service.txt"
    adb shell input keyevent KEYCODE_VOLUME_UP
    sleep 1
    adb shell input keyevent KEYCODE_VOLUME_DOWN
    sleep 4
    adb logcat -d -s AndroidRuntime:E iOSVolumeA11y:D iOSVolume:E > "$out/hud.txt"
    grep -q 'HUD shown' "$out/hud.txt"
    grep -q 'HUD hidden' "$out/hud.txt"
    ! grep -Eq 'FATAL EXCEPTION|Glass shader failed|Mixer draw failed' "$out/hud.txt"
    adb shell settings delete secure enabled_accessibility_services
    adb shell settings put secure accessibility_enabled 0
    echo "Accessibility service and volume HUD smoke test passed"
    exit 0
  fi
done
echo "Dashboard not visible; see diagnostics"
exit 1
