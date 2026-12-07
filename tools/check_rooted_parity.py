# Original source pinned to f90226ba5cf1faf5b1449b8aaeed55cd6484577d. Fail on accidental visual/animation drift.
import hashlib
import json
from pathlib import Path
pinned=json.loads(Path("tools/rooted_parity.json").read_text())
for path, expected in pinned["blobs"].items():
    raw=Path(path).read_bytes()
    actual=hashlib.sha1(b"blob "+str(len(raw)).encode()+b"\0"+raw).hexdigest()
    assert actual==expected, "Rooted renderer drift: "+path
for item in pinned["sections"]:
    code=Path(item["file"]).read_text()
    start=code.index(item["start"])
    end=code.index(item["end"],start)
    assert code[start:end]==item["source"], "Rooted animation drift: "+item["file"]+" "+item["start"]
print("Rooted visual parity passed:",len(pinned["blobs"]),"identical files and",len(pinned["sections"]),"animation/render sections")
