from pathlib import Path
import xml.etree.ElementTree as ET
root = Path("app/src/main")
ns = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(root / "AndroidManifest.xml").getroot()
perms = {p.attrib[ns+"name"] for p in manifest.findall("uses-permission")}
assert "android.permission.INTERNET" not in perms
assert not list(root.rglob("ModuleMain.kt"))
assert not list(root.rglob("ScreenCaptureBridge.kt"))
assert not (root / "resources/META-INF/xposed").exists()
service = manifest.find("application/service")
assert service.attrib[ns+"permission"] == "android.permission.BIND_ACCESSIBILITY_SERVICE"
assert manifest.find("application/provider") is None
accessibility = ET.parse(root/"res/xml/volume_hud_service.xml").getroot()
assert accessibility.attrib[ns+"canRequestFilterKeyEvents"] == "true"
assert accessibility.attrib[ns+"canTakeScreenshot"] == "true"
for name in ["VolumeHudService", "CapsuleView", "GlassMixerView", "RootlessBackdrop", "MainActivity", "LandscapeGlassRenderer", "LandscapeFullGlass", "GlassBoardPillOptics"]:
    assert list(root.rglob(name+".kt")), name
print("Rootless source structure and permissions checks passed.")

# Guard source-level visual parity against the original rooted module.
exec(compile(Path("tools/check_rooted_parity.py").read_text(),"tools/check_rooted_parity.py","exec"))
