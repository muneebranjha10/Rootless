#!/usr/bin/env bash
set -euo pipefail
pkg=com.s23hype.iosvolume.a11y
activity=com.s23hype.iosvolume.LiteSettingsActivity
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell input keyevent 82
adb logcat -c
adb shell am start -W -n "$pkg/$activity"
sleep 3
adb shell pidof "$pkg"
adb shell uiautomator dump /sdcard/iosvolume-smoke.xml
adb pull /sdcard/iosvolume-smoke.xml /tmp/iosvolume-smoke.xml
grep -q 'Your volume, your style' /tmp/iosvolume-smoke.xml
! grep -q 'iOSVolume recovery' /tmp/iosvolume-smoke.xml
adb logcat -d -s AndroidRuntime:E iOSVolumeLite:E > /tmp/iosvolume-smoke.log
cat /tmp/iosvolume-smoke.log
! grep -q 'Dashboard failed\|FATAL EXCEPTION' /tmp/iosvolume-smoke.log
