# Milestone 2 regression tests: AI fire overlay commands, undo/redo history, clip move/trim PATCH, FFmpeg export + WebSocket
import asyncio
import json
import threading
import time
import uuid

import pytest
import requests
import websockets

BASE_URL = None
with open("/app/frontend/.env") as f:
    for line in f:
        if line.startswith("REACT_APP_BACKEND_URL="):
            BASE_URL = line.split("=", 1)[1].strip().rstrip("/")
assert BASE_URL
API = f"{BASE_URL}/api"
WS = BASE_URL.replace("https://", "wss://").replace("http://", "ws://") + "/api/ws/events"
FIXTURE = "/app/tests/fixtures/sample.mp4"


def H(tok):
    return {"Authorization": f"Bearer {tok}"}


@pytest.fixture(scope="module")
def tok():
    email = f"test_m2_{uuid.uuid4().hex[:8]}@example.com"
    r = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST M2"})
    assert r.status_code == 201, r.text
    return r.json()["token"]


def _project(tok, name):
    r = requests.post(f"{API}/projects", json={"name": name}, headers=H(tok))
    assert r.status_code == 201, r.text
    return r.json()["id"]


def _media(tok, pid):
    with open(FIXTURE, "rb") as fh:
        r = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("sample.mp4", fh, "video/mp4")},
                          data={"durationMs": "6000", "width": "640", "height": "360"})
    assert r.status_code == 201, r.text
    return r.json()


def _tracks(tok, pid):
    r = requests.get(f"{API}/projects/{pid}/timeline", headers=H(tok))
    assert r.status_code == 200
    return {t["name"]: t for t in r.json()["tracks"]}


def _clips(tok, pid):
    return sorted([(c["id"], c["trackId"], c["startMs"], c["durationMs"], c["sourceInMs"], c.get("effectType"), c.get("opacity"))
                   for t in _tracks(tok, pid).values() for c in t["clips"]])


def _cmd(tok, pid, text):
    r = requests.post(f"{API}/projects/{pid}/commands", json={"text": text}, headers=H(tok), timeout=90)
    assert r.status_code == 201, r.text
    print(text, "=>", r.json()["status"], r.json().get("statusMessage"))
    return r.json()


@pytest.fixture(scope="module")
def proj(tok):
    pid = _project(tok, "TEST_M2")
    m = _media(tok, pid)
    yield pid, m
    requests.delete(f"{API}/projects/{pid}", headers=H(tok))


# Health + fire asset
def test_health_and_fire_asset():
    d = requests.get(f"{API}/health").json()
    assert d["aiEngine"] == {"model": "gpt-5.4", "status": "CONFIGURED"}
    assert d["renderEngine"]["status"] == "UP" and d["renderEngine"]["fireAsset"] == "READY"
    r = requests.get(f"{API}/assets/fire")
    assert r.status_code == 200 and r.headers["content-type"].startswith("video/mp4") and len(r.content) > 1000


# AI fire overlay commands
def test_ai_fire_commands(tok, proj):
    pid, m = proj
    t = _tracks(tok, pid)
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": m["id"]}, headers=H(tok)).status_code == 201
    d = _cmd(tok, pid, "Add a fire overlay from 10 to 15 seconds")
    assert d["status"] == "APPLIED"
    v2 = _tracks(tok, pid)["V2"]["clips"]
    assert len(v2) == 1
    c = v2[0]
    assert c["startMs"] == 10000 and c["durationMs"] == 5000 and c["effectType"] == "overlay.fire" and c["videoId"] is None
    assert abs(c["opacity"] - 0.85) < 0.02
    d = _cmd(tok, pid, "Reduce the opacity of the fire effect")
    assert d["status"] == "APPLIED"
    op2 = _tracks(tok, pid)["V2"]["clips"][0]["opacity"]
    assert op2 < 0.85
    d = _cmd(tok, pid, "Add a glitch transition")
    assert d["status"] == "UNSUPPORTED" and d["statusMessage"]
    d = _cmd(tok, pid, "Add a fire overlay from 12 to 14 seconds")
    assert d["status"] == "FAILED" and "overlap" in d["statusMessage"].lower()
    assert len(_tracks(tok, pid)["V2"]["clips"]) == 1
    # history: undo opacity -> 0.85 back
    h = requests.get(f"{API}/projects/{pid}/history", headers=H(tok)).json()
    assert h["canUndo"] and h["undoLabel"].startswith("AI:")
    assert requests.post(f"{API}/projects/{pid}/history/undo", headers=H(tok)).status_code == 200
    assert abs(_tracks(tok, pid)["V2"]["clips"][0]["opacity"] - 0.85) < 0.02
    assert requests.post(f"{API}/projects/{pid}/history/redo", headers=H(tok)).status_code == 200
    assert abs(_tracks(tok, pid)["V2"]["clips"][0]["opacity"] - op2) < 0.001
    # locked V2 -> FAILED
    v2id = _tracks(tok, pid)["V2"]["id"]
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{v2id}", json={"locked": True}, headers=H(tok))
    d = _cmd(tok, pid, "Add a fire overlay from 20 to 22 seconds")
    assert d["status"] == "FAILED" and "lock" in d["statusMessage"].lower()
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{v2id}", json={"locked": False}, headers=H(tok))


# Clip move / trim PATCH
def test_patch_clip(tok, proj):
    pid, m = proj
    t = _tracks(tok, pid)
    v1 = t["V1"]["clips"][0]
    fire = t["V2"]["clips"][0]
    url = f"{API}/projects/{pid}/timeline/clips"
    r = requests.post(url, json={"trackId": t["V1"]["id"], "videoId": m["id"], "startMs": 20000}, headers=H(tok))
    assert r.status_code == 201
    second = r.json()
    # trim start
    r = requests.patch(f"{url}/{v1['id']}", json={"startMs": 500, "durationMs": 4000, "sourceInMs": 1000}, headers=H(tok))
    assert r.status_code == 200, r.text
    assert (r.json()["startMs"], r.json()["durationMs"], r.json()["sourceInMs"]) == (500, 4000, 1000)
    c = [x for x in _tracks(tok, pid)["V1"]["clips"] if x["id"] == v1["id"]][0]
    assert (c["startMs"], c["durationMs"], c["sourceInMs"]) == (500, 4000, 1000)
    assert requests.patch(f"{url}/{v1['id']}", json={"durationMs": 50}, headers=H(tok)).status_code == 400
    assert requests.patch(f"{url}/{v1['id']}", json={"sourceInMs": 3000, "durationMs": 4000}, headers=H(tok)).status_code == 400
    assert requests.patch(f"{url}/{v1['id']}", json={"startMs": 19000}, headers=H(tok)).status_code == 409
    # effect clip trimmed freely, must stay on overlay
    r = requests.patch(f"{url}/{fire['id']}", json={"startMs": 9000, "durationMs": 30000}, headers=H(tok))
    assert r.status_code == 200 and r.json()["durationMs"] == 30000 and r.json()["effectType"] == "overlay.fire"
    assert requests.patch(f"{url}/{fire['id']}", json={"trackId": t["V1"]["id"]}, headers=H(tok)).status_code == 400
    requests.patch(f"{url}/{fire['id']}", json={"startMs": 10000, "durationMs": 5000}, headers=H(tok))
    # locked track
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"locked": True}, headers=H(tok))
    assert requests.patch(f"{url}/{v1['id']}", json={"startMs": 0}, headers=H(tok)).status_code == 409
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"locked": False}, headers=H(tok))
    requests.delete(f"{url}/{second['id']}", headers=H(tok))


# Undo / redo exact state restore for every mutation
def test_undo_redo_all_mutations(tok):
    pid = _project(tok, "TEST_M2_hist")
    try:
        m = _media(tok, pid)
        hurl = f"{API}/projects/{pid}/history"
        assert requests.post(f"{hurl}/undo", headers=H(tok)).status_code == 409
        assert requests.post(f"{hurl}/redo", headers=H(tok)).status_code == 409
        t = _tracks(tok, pid)
        url = f"{API}/projects/{pid}/timeline/clips"
        states = [_clips(tok, pid)]
        c1 = requests.post(url, json={"trackId": t["V1"]["id"], "videoId": m["id"]}, headers=H(tok)).json()
        states.append(_clips(tok, pid))
        requests.patch(f"{url}/{c1['id']}", json={"startMs": 2000}, headers=H(tok))
        states.append(_clips(tok, pid))
        requests.patch(f"{url}/{c1['id']}", json={"durationMs": 3000, "sourceInMs": 500}, headers=H(tok))
        states.append(_clips(tok, pid))
        requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"muted": True}, headers=H(tok))
        assert requests.get(hurl, headers=H(tok)).json()["undoLabel"].lower().startswith("mute")
        requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"muted": False}, headers=H(tok))
        requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['A1']['id']}", json={"locked": True}, headers=H(tok))
        assert _tracks(tok, pid)["A1"]["locked"] is True
        r = requests.post(f"{hurl}/undo", headers=H(tok))
        assert r.status_code == 200 and r.json()["canRedo"]
        assert _tracks(tok, pid)["A1"]["locked"] is False
        requests.post(f"{hurl}/undo", headers=H(tok))  # unmute
        requests.post(f"{hurl}/undo", headers=H(tok))  # mute
        assert _tracks(tok, pid)["V1"]["muted"] is False
        assert requests.delete(f"{url}/{c1['id']}", headers=H(tok)).status_code == 204
        h = requests.get(hurl, headers=H(tok)).json()
        assert h["canRedo"] is False, "new mutation must clear redo"
        assert _clips(tok, pid) == states[0]
        # undo delete restores same id
        requests.post(f"{hurl}/undo", headers=H(tok))
        assert _clips(tok, pid) == states[3]
        for expected in [states[2], states[1], states[0]]:
            assert requests.post(f"{hurl}/undo", headers=H(tok)).status_code == 200
            assert _clips(tok, pid) == expected
        assert requests.post(f"{hurl}/undo", headers=H(tok)).status_code == 409
        for expected in [states[1], states[2], states[3]]:
            assert requests.post(f"{hurl}/redo", headers=H(tok)).status_code == 200
            assert _clips(tok, pid) == expected
    finally:
        requests.delete(f"{API}/projects/{pid}", headers=H(tok))


def _ws_listen(url, out, stop):
    async def run():
        try:
            async with websockets.connect(url, open_timeout=15) as ws:
                out.append({"connected": True})
                while not stop.is_set():
                    try:
                        msg = await asyncio.wait_for(ws.recv(), timeout=1)
                        out.append(json.loads(msg))
                    except asyncio.TimeoutError:
                        pass
        except Exception as e:
            out.append({"error": repr(e)})
    asyncio.run(run())


# Export + WebSocket live progress
def test_export_flow(tok, proj):
    pid, _ = proj
    msgs, stop = [], threading.Event()
    th = threading.Thread(target=_ws_listen, args=(f"{WS}?token={tok}", msgs, stop), daemon=True)
    th.start()
    time.sleep(3)
    assert msgs and msgs[0].get("connected"), msgs
    r = requests.post(f"{API}/projects/{pid}/exports", headers=H(tok))
    assert r.status_code == 201, r.text
    job = r.json()
    assert job["status"] in ("QUEUED", "RUNNING")
    r2 = requests.post(f"{API}/projects/{pid}/exports", headers=H(tok))
    assert r2.status_code == 409, r2.text
    deadline = time.time() + 90
    final = None
    while time.time() < deadline:
        lst = requests.get(f"{API}/projects/{pid}/exports", headers=H(tok)).json()
        final = [j for j in lst if j["id"] == job["id"]][0]
        if final["status"] in ("COMPLETED", "FAILED"):
            break
        time.sleep(1)
    time.sleep(1)
    stop.set()
    th.join(5)
    print("final", final)
    assert final["status"] == "COMPLETED", final
    assert final["progress"] == 1.0 and final["sizeBytes"] > 0
    evs = [m["job"] for m in msgs if m.get("type") == "export" and m["job"]["id"] == job["id"]]
    print("ws events", [(e["status"], e["progress"]) for e in evs])
    assert evs and evs[-1]["status"] == "COMPLETED"
    progs = [e["progress"] for e in evs]
    assert progs == sorted(progs)
    u = requests.get(f"{API}/projects/{pid}/exports/{job['id']}/download-url", headers=H(tok))
    assert u.status_code == 200
    d = requests.get(BASE_URL + u.json()["url"])
    assert d.status_code == 200 and d.headers["content-type"].startswith("video/mp4") and len(d.content) == final["sizeBytes"]
    assert requests.get(f"{API}/exports/{job['id']}/download").status_code == 404


def test_export_empty_and_ws_bad_token(tok):
    pid = _project(tok, "TEST_M2_empty")
    try:
        r = requests.post(f"{API}/projects/{pid}/exports", headers=H(tok))
        assert r.status_code == 400, r.text
    finally:
        requests.delete(f"{API}/projects/{pid}", headers=H(tok))
    msgs, stop = [], threading.Event()
    th = threading.Thread(target=_ws_listen, args=(f"{WS}?token=garbage", msgs, stop), daemon=True)
    th.start()
    th.join(20)
    stop.set()
    # Edge proxy may answer 101 then close immediately; either way no session must survive / no messages
    assert msgs and "error" in msgs[-1], msgs
    assert not any(m.get("type") for m in msgs), msgs
