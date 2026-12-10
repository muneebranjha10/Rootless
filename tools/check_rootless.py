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
assert a.attrib[ns+"canTakeScreenshot"]=="false"
assert a.attrib[ns+"canRetrieveWindowContent"]=="false"
def source(name): return next(root.rglob(name+".kt")).read_text()
assert "takeScreenshot" not in source("RootlessBackdrop")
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
print("Lite capture-free compatibility checks passed.")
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

assert "FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION" in source("LiveBlurCaptureService")
assert "createScreenCaptureIntent()" in ui
assert "SetupTextReveal.play" in ui
assert "width>=screenW && height>=screenH" in source("LiveBlurCaptureService")
assert "publishProjectedBlur" in source("VolumeHudService")
