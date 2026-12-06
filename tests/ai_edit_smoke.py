"""Quick API smoke test for the AI editing commands (run: python3 tests/ai_edit_smoke.py [model])."""
import json
import sys
import time
import uuid

import requests

BASE = "http://localhost:8001/api"
MODEL = sys.argv[1] if len(sys.argv) > 1 else "rules"
s = requests.Session()
email = f"edit-{uuid.uuid4().hex[:6]}@example.com"
tok = s.post(f"{BASE}/auth/register", json={"email": email, "password": "Passw0rd!x", "displayName": "Edit"}).json()["token"]
s.headers["Authorization"] = f"Bearer {tok}"
pid = s.post(f"{BASE}/projects", json={"name": "AI edit", "width": 1920, "height": 1080, "frameRate": 30}).json()["id"]
with open("/app/tests/fixtures/sample.mp4", "rb") as f:
    m = s.post(f"{BASE}/projects/{pid}/media", files={"file": ("sample.mp4", f, "video/mp4")}).json()
print("media", m["durationMs"], m["status"])
tl = s.get(f"{BASE}/projects/{pid}/timeline").json()
v1 = next(t for t in tl["tracks"] if t["name"] == "V1")
clip = s.post(f"{BASE}/projects/{pid}/timeline/clips", json={"trackId": v1["id"], "videoId": m["id"]}).json()


def cmd(text, sel=None, approve=True):
    t0 = time.time()
    r = s.post(f"{BASE}/projects/{pid}/commands", json={"text": text, "selectedClipId": sel, "model": MODEL}).json()
    line = f"[{time.time()-t0:4.1f}s] {text!r} -> {r.get('status')} ({r.get('engine')}): {r.get('statusMessage')}"
    if r.get("status") == "PROPOSED":
        line += "\n      ops: " + json.dumps([o["operation"] for o in r["operations"]])
        if approve:
            a = s.post(f"{BASE}/projects/{pid}/commands/{r['id']}/approve").json()
            line += f"\n      approve -> {a['status']}: {a['statusMessage']}"
            r = a
    print(line)
    return r


def clips(track):
    tl = s.get(f"{BASE}/projects/{pid}/timeline").json()
    return next(t for t in tl["tracks"] if t["name"] == track)["clips"]


cid = clip["id"]
cmd("Trim this clip from 1 to 9 seconds.", cid)
print("  V1:", [(c["startMs"], c["durationMs"], c["sourceInMs"]) for c in clips("V1")])
cmd("Split the selected clip at 4 seconds.", cid)
v = clips("V1")
print("  V1:", [(c["startMs"], c["durationMs"], c["sourceInMs"]) for c in v])
cmd("Merge the first two clips.")
v = clips("V1")
print("  V1:", [(c["startMs"], c["durationMs"], c["sourceInMs"]) for c in v])
cid = v[0]["id"]
cmd("Move this clip to 2 seconds.", cid)
cmd("Make this clip twice as fast.", cid)
cmd("Add fire from 3 to 5 seconds.")
cmd("Change the fire opacity to 40%.")
cmd("Make this clip black and white.", cid)
cmd("Add the title CINEMATIC INTRO at the beginning.")
cmd("Add a fade in transition.", cid)
cmd("Reduce the volume of this clip to 30%.", cid)
cmd("Mute the original audio.")
cmd("Delete the selected clip.", cid, approve=False)
cmd("Export the video as 4K")
print("V3:", [(c["effectType"], c["opacity"], c["startMs"]) for c in clips("V3")])
print("T1:", [(c["videoName"], c["startMs"], c["durationMs"]) for c in clips("T1")])
print("V1:", [(c["speed"], c["volume"], c["startMs"], c["durationMs"], [e["kind"] for e in c["effects"]]) for c in clips("V1")])
print("history", s.get(f"{BASE}/projects/{pid}/history").json())
print("project", pid, email)
