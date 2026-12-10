from pathlib import Path
import xml.etree.ElementTree as ET
root=Path("app/src/main")
ns="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"AndroidManifest.xml").getroot()
assert not any(p.attrib[ns+"name"]=="android.permission.INTERNET" for p in manifest.findall("uses-permission"))
assert manifest.find("application/provider") is None
assert any(s.attrib.get(ns+"permission")=="android.permission.BIND_ACCESSIBILITY_SERVICE" for s in manifest.findall("application/service"))
assert not list(root.rglob("Shizuku*.kt"))
assert not list(root.rglob("ModuleMain.kt"))
assert not (root/"resources/META-INF/xposed").exists()
a=ET.parse(root/"res/xml/volume_hud_service.xml").getroot()
assert a.attrib[ns+"canRequestFilterKeyEvents"]=="true"
assert a.attrib[ns+"canTakeScreenshot"]=="true"
assert a.attrib[ns+"canRetrieveWindowContent"]=="true"
def source(name): return next(root.rglob(name+".kt")).read_text()
assert "takeScreenshotOfWindow" in source("RootlessBackdrop")
assert "takeScreenshot(" not in source("RootlessBackdrop")
assert "RootlessOptions.capture(service)" in source("RootlessBackdrop")
assert "rootlessLite().forDisplay" in source("VolumeHudService")
assert "next.rootlessLite()" in source("MainActivity")
assert "FLAG_BLUR_BEHIND" in source("VolumeHudService")
assert "isCrossWindowBlurEnabled" in source("VolumeHudService")
assert "lp.blurBehindRadius=radius" in source("VolumeHudService")
assert "a*.48f" in source("GlassMaterial")
assert "Native screen blur (experimental)" in source("LiteSettingsActivity")
assert "this.min=0;this.max=span" in source("LiteSettingsActivity")
assert "VolumeSettings.read(this).rootlessLite()" in source("LiteSettingsActivity")
assert "showRecovery" in source("LiteSettingsActivity")
assert Path("tools/smoke_launch.sh").exists()
assert manifest.find("application/activity").attrib[ns+"name"].endswith("LiteSettingsActivity")
assert "exactLandscapeMode=false" in source("VolumeSettings")
assert "shizuku" not in Path("app/build.gradle.kts").read_text().lower()
print("Lite window-only capture compatibility checks passed.")
# Preserve original renderer and motion source, excluding the intentional opaque fallback.
exec(compile(Path("tools/check_rooted_parity.py").read_text(),"tools/check_rooted_parity.py","exec"))

# Regression: don't access PhoneWindow.insetsController before decor installation.
ui=source('LiteSettingsActivity')
assert 'window.insetsController?' not in ui
assert ui.index('setContentView(root)') < ui.index('root.windowInsetsController?')
assert 'Enable and test native blur' in ui

profile=source("DeviceProfile")
assert "Build.VERSION.SDK_INT" in profile and "isCrossWindowBlurEnabled" in profile
assert "DeviceProfile.maxBlur(this)" in source("VolumeHudService")
assert "Confirm brand" in ui and "Confirm Android version" in ui and "Continue to community" in ui
assert "WelcomeFlow.openChannel(this)" in ui and "Continue to iOSVolume" in ui
assert "VolumeHudService.isEnabled(c)&&VolumeHudService.isConnected()" in profile

assert "SetupTextReveal.play" in ui

assert not list(root.rglob("LiveBlurCaptureService.kt"))
assert "FOREGROUND_SERVICE_MEDIA_PROJECTION" not in (root/"AndroidManifest.xml").read_text()
assert "HardwareRenderer" in source("WindowGpuBlur")
assert "Allow live window blur?" in ui

assert "340L" in source("RootlessBackdrop")
assert "real capture FPS" in source("RootlessBackdrop")
assert "RuntimeShader" in source("BackdropTransition")
assert "Smooth blur transitions" in ui
assert "bitmap.copy(Bitmap.Config.ARGB_8888,false)" in source("WindowGpuBlur")

assert "EXIT_MAX_MS = 900L" in source("VolumeHudService")
assert "fillSpeed=140,shrinkSpeed=135" in source("VolumeHudService")
assert "previewCompactStep" in source("CapsuleView")
assert "view.visibility=View.INVISIBLE" in source("VolumeHudService")
assert "returningPrimary" in source("GlassMixerView")

assert "anchorRootlessExit(vis)" in source("CapsuleView")
assert "rootlessExitShape" in source("CapsuleView")
assert "capsule?.beginRootlessExit()" in source("VolumeHudService")
assert "pendingWindowSurface" in source("GlassMaterial")
assert "duration=if(old==null)150L else 300L" in source("BackdropTransition")
assert "view.postInvalidateOnAnimation()" in source("BackdropTransition")

assert "mixerReturnSlot" in source("VolumeHudService")
assert "root.animate().alpha(0f).setDuration(180L)" in source("VolumeHudService")
assert "closeRootlessStationary" in source("GlassMixerView")
assert "TYPE_INPUT_METHOD" in source("RootlessBackdrop")
assert "selectedBounds==bounds" in source("RootlessBackdrop")

svc=source("VolumeHudService")
portrait=svc[svc.index("if(!settings.horizontalBar){",svc.index("private fun closeMixer()")):svc.index("val cap=capsule",svc.index("private fun closeMixer()"))]
assert "resizeWindow(" not in portrait and "resetOverlayState()" in portrait
assert "dragRevision.get()" in svc and "generation!=keyGeneration" in svc
assert "callbackWatchdog" in source("RootlessBackdrop") and "serial!=requestSerial" in source("RootlessBackdrop")
assert "syncingBlurSwitches" in ui

assert "consumedKeys.remove(code)" in svc
assert "recentLocalChange" in svc and "recordLocalChange" in svc
assert "releaseDragWorker" in svc and "keyQueued || firstStepDown==null" in svc
assert "main.postDelayed(expiry,1000L)" in source("RootlessBackdrop")
assert "Accessibility service and volume HUD smoke test passed" in Path("tools/smoke_launch.sh").read_text()
