# iOSVolume Rootless — 1.3.1 beta 2

An experimental rootless port of [iOSVolume 1.3.1](https://github.com/muneebranjha10/iOSVolume/tree/f90226ba5cf1faf5b1449b8aaeed55cd6484577d), using the supplied iOSVolume rootless 1.0.25 accessibility service as its base. No root, Magisk or LSPosed is required.

## What's in this port

- Shared original settings interface, AMOLED glass, color and lighting controls, motion studio, previews, localization, capsule renderer, speaker and edge animation, landscape glass renderer, presets, compact/expanded HUD and Dynamic Island-style mode.
- Original rootless audio worker with corrected target rounding, key handling, rootless overlay geometry, compact restoration, and mixer open/close integration.
- System audio mixer, sound settings shortcut, route icon, optional double-tap media mute and output switching when supported.
- Optional Android 14+ active-window screenshot input for the original glass shaders. Capture is off by default, is in memory only, does not read accessibility node text or save/send screenshots, and stops when the HUD closes or the screen locks. Android may refuse secure windows. Actual sampling is not the privileged continuous full-display capture of the rooted module.
- Android 13+ regular renderer and public audio controls.

## Optional Shizuku backend (beta 2)

Start Shizuku via wireless debugging and authorize from Rootless setup. The experimental direct media slider is off by default and uses one bounded shell media-volume target on the existing worker. Hardware buttons and other streams retain the ordinary Android path. Disconnected mode falls back to Accessibility. No root, arbitrary shell interface or screen capture through Shizuku. Device support requires testing.

The original shader and animation parity checks remain unchanged. Live window screenshots are still restricted to about 3 FPS; no high-speed capture or pixel-identical rendering is claimed.

## Setup

Install the debug APK from a successful GitHub Actions run. Open the app, enable its accessibility service, and use Volume controls → Rootless setup to test the HUD, choose key replacement or optional live-window glass, and open sound settings. If sideload restrictions prevent enabling the service, review Android's restricted-settings warning in App info. The accessibility service is user-controlled and can be disabled at any time.

## Compatibility and status

This is a **source port, not a device-tested stable release**. Android and OEMs control key delivery, volume policy, fixed-volume routes, lock-screen overlays, and screenshots. Key replacement may fail and the stock panel can remain visible; use passive mode or disable the service if necessary. Privileged per-app volume attenuation, hidden Samsung fine-volume APIs, SystemUI injection and unrestricted screen sampling are not available through public rootless APIs. The Apps tab is replaced with a Sound settings shortcut. Native DND and call policies are not bypassed.

The debug build uses the existing rootless application ID `com.s23hype.iosvolume.a11y`; a differently signed previous APK may require uninstalling it before installing. The root module repository is unchanged. Check Actions for actual build status. Visual matching, audio routing, key repeat, rotation, lock-screen behavior, capture fallback and battery usage require real-device testing.

## Building

Use JDK 21, Gradle 8.13 and Android SDK 36:
```sh
gradle :app:assembleDebug
```

Source checks: `python3 tools/check_rootless.py`.

## Credits

Original iOSVolume by s23_hype; uploaded rootless 1.0.25 base and original contributors. GlassLayer and AndroidLiquidGlass licenses retained in `app/src/main/assets/licenses/`. See LICENSE (GPL-3.0) and ORIGINAL_README.md.
