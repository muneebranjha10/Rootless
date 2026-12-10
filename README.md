# iOSVolume Rootless Public Beta — 1.4.4

A smaller Android 13+ accessibility volume overlay by s23_hype. No root, Shizuku, LSPosed, screen capture or network permission.

## 1.4.4 second release audit
Pair consumed hardware key down/up across resets; suppress recent duplicate local volume notifications, refresh audio caches after adjustment, reconcile newer drag requests, and allow stock key handling if custom UI fails before the key is queued. Portrait fade has a watchdog; stale blur expires independently of capture callback completion, busy capture polling is reduced, and the first frame fades in. CI now also enables Accessibility on its disposable emulator and checks volume HUD show/dismiss logs. No claim of full device compatibility or real 60 FPS capture.

## 1.4.3 release hardening
Portrait mixer now fades out in its current window (180 ms) and dismisses the HUD completely; no morph back to a capsule or visible window resize. A new key press during the fade opens the normal capsule. Landscape retains the previous morph. Capture callback watchdog, stale-frame expiry, app-change invalidation during closing, audio drag revision guards, overlay teardown and mutually exclusive blur switch synchronization. GPU rendering and existing Android capture interval remain. Static checks and emulator startup are not physical-device animation tests.

## 1.4.2 public beta candidate
Portrait mixer close uses a 200 ms stationary dissolve into the original capsule screen slot rather than a vertical morph between mismatched slider positions. Horizontal mixer morph remains. Window capture source selection tolerates input-method and accessibility-overlay focus changes while rejecting active system windows. Published frames must match the selected app ID and bounds; only recent same-window frames can survive transient internal capture errors. Secure/invalid windows still clear immediately. No change to real capture rate. Device verification required.

## 1.4.1 public beta candidate
Anchored vertical dismissal uses the last visible capsule bounds and a monotonic horizontal retreat, avoiding vertical rebound during closing. Pending window blur uses a light translucent placeholder rather than a solid flash, with a first-frame fade and longer 300 ms vsync-paced crossfades. Reusable shader and normalized old/new texture coordinates support adaptive resolution. No true 60 FPS capture; physical display cadence is unmeasured. Protected/invalid windows still clear captured frames. Existing opt-in and solid mode remain.

## 1.4.0 public beta candidate
Faster compact rail fill and shape response through a transient motion profile; one visual hardware-step prediction is reconciled with the actual audio result. Shorter mixer transitions, early fade of the wide return sheet, synchronized final texture handoff, and a bounded 900 ms exit watchdog. Duplicate closing-window volume broadcasts are ignored. The four pinned original animation/render sections and GPU blur engine remain unchanged. Physical device testing required before release.

## 1.3.9 performance beta
Optional display-paced GPU crossfade between compatible captured frames; raw capture interval remains 340 ms. This is temporal smoothing, not motion interpolation or new background frames. Stable small bitmap ownership prevents ImageReader buffer reuse during drawing; worker processing adapts its pixel budget, and UI status reports measured capture FPS and processing time. Existing spring animations, native compositor blur, and window capture remain. No new privileged capture backend or Shizuku dependency. Test on real devices before public release.

## 1.3.8 GPU window blur
Removed MediaProjection and its foreground service. Optional Android 14+ Accessibility window capture is limited to about 3 updates/sec by Android; no full-display capture or node-tree reading. Uses the GPU blur stage adapted from drdisagree's GlassLayer 1.4.0 (GPL-3.0), with a CPU fallback. Captures only while the HUD is visible and unlocked, with explicit opt-in, and clears invalid frames. Protected windows remain protected. Native compositor blur remains optional. No claim of high-FPS or identical rooted glass. Original setup text reveals retained.

## 1.3.7 experimental live app blur (superseded)
Android 14+ optional MediaProjection session with user consent and foreground notification. Choose one full-screen app, not the entire display. Full-display-sized or unsuitable source geometry is conservatively rejected; protected content is never bypassed. Frames are downsampled and blurred on a worker, with a target maximum of about 24 updates/s (unmeasured). Approximate app bounds mapping, not exact per-window alignment. No raw images published, no storage or network permission. Stop via app, system sharing controls, or screen off. Native blur and solid fallback remain. First setup and community titles use a local blur-to-clear text reveal.

## 1.3.6 device onboarding
Confirm brand and Android version, enable Accessibility and wait for connection, then see an optional Telegram community popup. Setup state persists locally. Settings use real platform capability checks and conservative blur radius ranges; the selected profile supplies guidance and recommendations, not untested OEM-specific privileged APIs. Existing visual settings are preserved unless the user explicitly applies recommended settings.

## 1.3.5 dashboard startup fix
Emulator diagnostics confirmed a NullPointerException from PhoneWindow.getInsetsController before DecorView was installed. Optional system-bar styling now runs on the attached root after setContentView. Dashboard recovery no longer changes blur preferences. The home page has an explicit Enable and test native blur button; Android can still decline compositor blur on a particular device.

## 1.3.4 startup hardening
Explicit seekbar bounds, guarded legacy preferences and optional native blur, a classic-settings recovery path, and a CI Android 35 emulator launch check. The reported Samsung crash stack trace was unavailable, so this is a defensive fix rather than a confirmed root-cause diagnosis.

## New in 1.3.3
New compact AMOLED settings dashboard with Home, Style, Controls and About. Optional real compositor blur uses Android's public FLAG_BLUR_BEHIND and blur radius API. It blurs the **whole screen behind the overlay**, not just the capsule. Off by default; fallback is opaque when Android reports blur unavailable or rejects the window request. No screenshots, MediaProjection or Shizuku. Actual overlay blur behavior needs device testing.

## Included
- Original capsule spring, wave and particle motion and mixer transitions.
- Dark static volume capsule and system mixer, normal Android volume controls.
- Portrait/landscape layouts, positioning, fill/icon colors, edge glow, haptic feedback, visibility duration and volume percentage.
- Accessibility setup, real HUD test, and passive mode.

## Removed from Lite
Screenshot-based live blur, Liquid Glass refraction, capture permissions, Shizuku backend, reference optical layouts, individual app volume, advanced motion profiles, custom lock-screen panel and experimental extras. Legacy preferences are clamped when read and edited; the prior beta remains in Git history. The static surface intentionally differs from the original glass fallback.

## Setup
Enable Accessibility in Rootless setup and test the HUD. Android controls hardware key delivery, fixed-volume routes, ringer/DND policy and overlay availability; passive mode may show both panels. Use the stock panel if replacement fails. Android 13+ only. Actual device compatibility, animation FPS and audio behavior require physical testing.

Build with JDK 21, Gradle 8.13 and SDK 36. Run `python3 tools/check_rootless.py` and `gradle :app:assembleDebug`. Original source licenses are retained; see LICENSE and assets/licenses.
