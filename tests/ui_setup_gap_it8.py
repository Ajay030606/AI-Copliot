# Creates TEST_ projects for iteration-8 UI checks: gap+music project and trimmed-tail end-hold project. Prints ids.
import os
import requests

B = os.environ.get("REACT_APP_BACKEND_URL", "").rstrip("/") + "/api"
FX = "/app/tests/fixtures/"
s = requests.Session()
s.headers["Authorization"] = "Bearer " + s.post(f"{B}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo!2345"}).json()["token"]


def mk(name, files):
    pid = s.post(f"{B}/projects", json={"name": name, "width": 1280, "height": 720, "frameRate": 30}).json()["id"]
    ids = {f: s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)}).json()["id"] for f, ct in files}
    tracks = {t["name"]: t["id"] for t in s.get(f"{B}/projects/{pid}/timeline").json()["tracks"]}
    return pid, ids, tracks


def add(pid, track, vid):
    return s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": track, "videoId": vid}).json()["id"]


pid, ids, tr = mk("TEST_it8_gap", [("sample2.mp4", "video/mp4"), ("sample.mp4", "video/mp4"), ("music.mp3", "audio/mpeg")])
add(pid, tr["V1"], ids["sample2.mp4"])
c = add(pid, tr["V1"], ids["sample.mp4"])
print(s.patch(f"{B}/projects/{pid}/timeline/clips/{c}", json={"startMs": 6000}).status_code)
print(s.post(f"{B}/projects/{pid}/edits", json={"operations": [{"operation": "ADD_AUDIO", "media_id": ids["music.mp3"], "track": "A2", "start_sec": 0}]}).status_code)
tl = s.get(f"{B}/projects/{pid}/timeline").json()
print("GAP", pid, tl["durationMs"], [(t["name"], c["startMs"], c["durationMs"]) for t in tl["tracks"] for c in t["clips"]])

# trimmed tail: last clip ends before its media file ends
pid2, ids2, tr2 = mk("TEST_it8_trim_end", [("sample.mp4", "video/mp4")])
c2 = add(pid2, tr2["V1"], ids2["sample.mp4"])
print(s.post(f"{B}/projects/{pid2}/edits", json={"operations": [{"operation": "TRIM_CLIP", "clip_id": c2, "source_start": 0, "source_end": 3}]}).status_code)
tl = s.get(f"{B}/projects/{pid2}/timeline").json()
print("TRIM", pid2, tl["durationMs"], [(t["name"], c["startMs"], c["durationMs"], c["sourceInMs"]) for t in tl["tracks"] for c in t["clips"]])
