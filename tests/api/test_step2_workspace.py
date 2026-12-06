# Step 2 regression: real uploads (ffprobe metadata), 7-track layout, split, PUT timeline save, track mute/lock
import os
import uuid
import pytest
import requests

BASE_URL = None
with open("/app/frontend/.env") as f:
    for line in f:
        if line.startswith("REACT_APP_BACKEND_URL="):
            BASE_URL = line.split("=", 1)[1].strip().rstrip("/")
assert BASE_URL
API = f"{BASE_URL}/api"
FX = "/app/tests/fixtures"


def H(tok):
    return {"Authorization": f"Bearer {tok}"}


def _upload(tok, pid, path, name=None, ctype="video/mp4"):
    with open(path, "rb") as fh:
        return requests.post(f"{API}/projects/{pid}/media", headers=H(tok),
                             files={"file": (name or os.path.basename(path), fh, ctype)}, timeout=60)


def _tl(tok, pid):
    r = requests.get(f"{API}/projects/{pid}/timeline", headers=H(tok))
    assert r.status_code == 200, r.text
    return r.json()


def _tracks(tok, pid):
    return {t["name"]: t for t in _tl(tok, pid)["tracks"]}


def _state(tok, pid):
    return sorted((c["id"], c["trackId"], c["startMs"], c["durationMs"], c["sourceInMs"])
                  for t in _tl(tok, pid)["tracks"] for c in t["clips"])


@pytest.fixture(scope="module")
def tok():
    email = f"test_s2_{uuid.uuid4().hex[:8]}@example.com"
    r = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST S2"})
    assert r.status_code == 201, r.text
    return r.json()["token"]


@pytest.fixture(scope="module")
def pid(tok):
    r = requests.post(f"{API}/projects", json={"name": "TEST_Step2"}, headers=H(tok))
    assert r.status_code == 201
    p = r.json()["id"]
    yield p
    requests.delete(f"{API}/projects/{p}", headers=H(tok))


@pytest.fixture(scope="module")
def mp4(tok, pid):
    r = _upload(tok, pid, f"{FX}/sample.mp4")
    assert r.status_code == 201, r.text
    return r.json()


# Track layout
def test_new_project_seven_tracks(tok, pid):
    tr = _tl(tok, pid)["tracks"]
    assert [(t["name"], t["label"], t["type"]) for t in tr] == [
        ("T1", "Text & Captions", "TEXT"), ("V3", "Effects & Overlays", "OVERLAY"), ("V2", "Secondary Video", "VIDEO"),
        ("V1", "Main Video", "VIDEO"), ("A1", "Original Audio", "AUDIO"), ("A2", "Background Music", "AUDIO"),
        ("A3", "Sound Effects", "AUDIO")]
    assert [t["position"] for t in tr] == list(range(7))


def test_launch_teaser_migrated():
    r = requests.post(f"{API}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo-pass-2026"})
    assert r.status_code == 200
    t = r.json()["token"]
    projs = requests.get(f"{API}/projects", headers=H(t)).json()
    lt = [p for p in projs if p["name"] == "Launch Teaser"]
    assert lt, [p["name"] for p in projs]
    tr = _tl(t, lt[0]["id"])["tracks"]
    names = [(x["name"], x["type"]) for x in tr]
    print(names)
    assert names == [("T1", "TEXT"), ("V3", "OVERLAY"), ("V2", "VIDEO"), ("V1", "VIDEO"), ("A1", "AUDIO"), ("A2", "AUDIO"), ("A3", "AUDIO")]


# Uploads with server-measured metadata
@pytest.mark.parametrize("fname,ctype,dur,codec,expect_ct", [
    ("sample.mp4", "video/mp4", 6000, "h264", "video/mp4"),
    ("sample3.webm", "video/webm", 3000, "vp9", "video/webm"),
    ("sample4.mov", "video/quicktime", 3000, "h264", "video/quicktime"),
])
def test_upload_formats(tok, pid, fname, ctype, dur, codec, expect_ct):
    r = _upload(tok, pid, f"{FX}/{fname}", ctype=ctype)
    assert r.status_code == 201, r.text
    m = r.json()
    print(m)
    assert abs(m["durationMs"] - dur) <= 100
    assert m["videoCodec"] == codec and m["status"] == "READY" and m["hasThumbnail"] is True
    assert m["width"] > 0 and m["height"] > 0 and m["contentType"] == expect_ct
    assert m["sizeBytes"] == os.path.getsize(f"{FX}/{fname}") and m["originalFilename"] == fname
    g = requests.get(f"{API}/projects/{pid}/media/{m['id']}", headers=H(tok))
    assert g.status_code == 200 and g.json()["durationMs"] == m["durationMs"]
    if fname != "sample.mp4":
        assert requests.delete(f"{API}/projects/{pid}/media/{m['id']}", headers=H(tok)).status_code == 204


def test_upload_rejections(tok, pid):
    r = _upload(tok, pid, f"{FX}/fake.mp4")
    assert r.status_code == 400 and "could not be read" in r.text, r.text
    r = _upload(tok, pid, "/app/README.md", ctype="text/markdown")
    assert r.status_code == 415, r.text
    r = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("empty.mp4", b"", "video/mp4")})
    assert r.status_code == 400
    # failed uploads must not leave media rows
    names = [m["originalFilename"] for m in requests.get(f"{API}/projects/{pid}/media", headers=H(tok)).json()]
    assert "fake.mp4" not in names and "README.md" not in names


def test_stream_thumbnail(tok, pid, mp4):
    r = requests.get(f"{API}/projects/{pid}/media/{mp4['id']}/stream-url", headers=H(tok))
    assert r.status_code == 200
    d = r.json()
    assert d["url"] and d["thumbnailUrl"]
    th = requests.get(BASE_URL + d["thumbnailUrl"])
    assert th.status_code == 200 and th.headers["content-type"].startswith("image/jpeg") and th.content[:2] == b"\xff\xd8"
    rng = requests.get(BASE_URL + d["url"], headers={"Range": "bytes=100-199"})
    assert rng.status_code == 206 and len(rng.content) == 100
    assert requests.get(f"{API}/media/{mp4['id']}/thumbnail").status_code == 404


# Split
def test_split(tok, pid, mp4):
    t = _tracks(tok, pid)
    c = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": mp4["id"], "startMs": 1000}, headers=H(tok)).json()
    before = _state(tok, pid)
    r = requests.post(f"{API}/projects/{pid}/timeline/clips/{c['id']}/split", json={"atMs": 3500}, headers=H(tok))
    assert r.status_code == 200, r.text
    a, b = r.json()
    assert a["id"] == c["id"] and (a["startMs"], a["durationMs"], a["sourceInMs"], a["sourceOutMs"]) == (1000, 2500, 0, 2500)
    assert (b["startMs"], b["durationMs"], b["sourceInMs"], b["sourceOutMs"]) == (3500, 3500, 2500, 6000)
    assert a["projectId"] == pid and "layer" in b
    assert len(_tracks(tok, pid)["V1"]["clips"]) == 2
    for at in (1050, 3450, 999, 7000):
        assert requests.post(f"{API}/projects/{pid}/timeline/clips/{b['id']}/split", json={"atMs": at}, headers=H(tok)).status_code == 400
    # undo restores single clip exactly
    assert requests.post(f"{API}/projects/{pid}/history/undo", headers=H(tok)).status_code == 200
    assert _state(tok, pid) == before
    assert requests.post(f"{API}/projects/{pid}/history/redo", headers=H(tok)).status_code == 200
    assert len(_tracks(tok, pid)["V1"]["clips"]) == 2


# Move between video tracks
def test_move_to_v2_and_restrictions(tok, pid, mp4):
    t = _tracks(tok, pid)
    c = t["V1"]["clips"][0]
    url = f"{API}/projects/{pid}/timeline/clips/{c['id']}"
    r = requests.patch(url, json={"trackId": t["V2"]["id"], "startMs": 0}, headers=H(tok))
    assert r.status_code == 200 and r.json()["trackId"] == t["V2"]["id"]
    assert any(x["id"] == c["id"] for x in _tracks(tok, pid)["V2"]["clips"])
    assert requests.patch(url, json={"trackId": t["T1"]["id"]}, headers=H(tok)).status_code == 400
    r = requests.patch(url, json={"trackId": t["V1"]["id"], "startMs": 1000}, headers=H(tok))
    assert r.status_code == 200


# Full-state save
def test_put_timeline(tok, pid, mp4):
    t = _tracks(tok, pid)
    v1 = t["V1"]["clips"]
    url = f"{API}/projects/{pid}/timeline"
    clips = [{"id": v1[0]["id"], "trackId": t["V2"]["id"], "videoId": mp4["id"], "startMs": 0, "durationMs": 2000, "sourceInMs": 500},
             {"id": v1[1]["id"], "trackId": t["V1"]["id"], "videoId": mp4["id"], "startMs": 2000, "durationMs": 3000, "sourceInMs": 3000},
             {"trackId": t["V1"]["id"], "videoId": mp4["id"], "startMs": 5000, "durationMs": 1000, "sourceInMs": 0}]
    r = requests.put(url, json={"clips": clips}, headers=H(tok))
    assert r.status_code == 200, r.text
    got = _tracks(tok, pid)
    assert [(c["id"], c["startMs"], c["durationMs"], c["sourceInMs"], c["sourceOutMs"]) for c in got["V2"]["clips"]] == [(v1[0]["id"], 0, 2000, 500, 2500)]
    assert len(got["V1"]["clips"]) == 2 and got["V1"]["clips"][0]["id"] == v1[1]["id"]
    good = _state(tok, pid)
    # overlap -> 409
    bad = [dict(clips[1]), dict(clips[2], startMs=4000)]
    assert requests.put(url, json={"clips": bad}, headers=H(tok)).status_code == 409
    # bounds -> 400
    assert requests.put(url, json={"clips": [dict(clips[1], sourceInMs=4000)]}, headers=H(tok)).status_code == 400
    assert requests.put(url, json={"clips": [dict(clips[1], durationMs=50)]}, headers=H(tok)).status_code == 400
    assert requests.put(url, json={"clips": [dict(clips[1], startMs=-1)]}, headers=H(tok)).status_code == 400
    # text track -> 400
    assert requests.put(url, json={"clips": [dict(clips[1], trackId=t["T1"]["id"])]}, headers=H(tok)).status_code == 400
    assert _state(tok, pid) == good  # failed saves change nothing
    # audio on video track -> 400
    with open(f"{FX}/sample.mp4", "rb") as fh:
        a = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("a.mp3", fh, "audio/mpeg")}).json()
    assert requests.put(url, json={"clips": [{"trackId": t["V1"]["id"], "videoId": a["id"], "startMs": 0, "durationMs": 1000, "sourceInMs": 0}]}, headers=H(tok)).status_code == 400
    requests.delete(f"{API}/projects/{pid}/media/{a['id']}", headers=H(tok))
    # locked track -> 409
    requests.patch(f"{url}/tracks/{t['V2']['id']}", json={"locked": True}, headers=H(tok))
    cur = [{"id": c["id"], "trackId": c["trackId"], "videoId": c["videoId"], "startMs": c["startMs"], "durationMs": c["durationMs"], "sourceInMs": c["sourceInMs"]}
           for tr in _tl(tok, pid)["tracks"] for c in tr["clips"]]
    assert requests.put(url, json={"clips": cur}, headers=H(tok)).status_code == 200  # unchanged locked track is fine
    moved = [dict(c, startMs=c["startMs"] + 100) if c["trackId"] == t["V2"]["id"] else c for c in cur]
    assert requests.put(url, json={"clips": moved}, headers=H(tok)).status_code == 409
    requests.patch(f"{url}/tracks/{t['V2']['id']}", json={"locked": False}, headers=H(tok))
    # undo of save restores previous state
    before = _state(tok, pid)
    requests.put(url, json={"clips": []}, headers=H(tok))
    assert _state(tok, pid) == []
    requests.post(f"{API}/projects/{pid}/history/undo", headers=H(tok))
    assert [x[2:] for x in _state(tok, pid)] == [x[2:] for x in before]


# Mute persists on video & audio tracks
def test_track_mute_persist(tok, pid):
    t = _tracks(tok, pid)
    for n in ("V2", "A3"):
        r = requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t[n]['id']}", json={"muted": True}, headers=H(tok))
        assert r.status_code == 200 and r.json()["muted"] is True
    t2 = _tracks(tok, pid)
    assert t2["V2"]["muted"] and t2["A3"]["muted"] and not t2["V1"]["muted"]
