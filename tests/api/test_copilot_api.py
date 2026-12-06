# Regression API tests for AI Video Editing Copilot (Java Spring Boot backend) via public URL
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
FIXTURE = "/app/tests/fixtures/sample.mp4"


def _register(prefix="TEST_user"):
    email = f"{prefix.lower()}_{uuid.uuid4().hex[:8]}@example.com"
    r = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST User"})
    assert r.status_code == 201, r.text
    d = r.json()
    return email, d["token"], d["user"]


def H(tok):
    return {"Authorization": f"Bearer {tok}"}


@pytest.fixture(scope="module")
def user_a():
    return _register("test_a")


@pytest.fixture(scope="module")
def user_b():
    return _register("test_b")


@pytest.fixture(scope="module")
def project(user_a):
    _, tok, _ = user_a
    r = requests.post(f"{API}/projects", json={"name": "TEST_Project"}, headers=H(tok))
    assert r.status_code == 201, r.text
    p = r.json()
    yield p
    requests.delete(f"{API}/projects/{p['id']}", headers=H(tok))


@pytest.fixture(scope="module")
def media(user_a, project):
    _, tok, _ = user_a
    with open(FIXTURE, "rb") as fh:
        r = requests.post(f"{API}/projects/{project['id']}/media", headers=H(tok),
                          files={"file": ("sample.mp4", fh, "video/mp4")},
                          data={"durationMs": "6000", "width": "640", "height": "360"})
    assert r.status_code == 201, r.text
    return r.json()


def _tracks(tok, pid):
    r = requests.get(f"{API}/projects/{pid}/timeline", headers=H(tok))
    assert r.status_code == 200
    return {t["name"]: t for t in r.json()["tracks"]}


# Health
def test_health():
    r = requests.get(f"{API}/health")
    assert r.status_code == 200
    d = r.json()
    print(d)
    assert d["status"] == "UP"
    assert d["springBootVersion"] == "3.5.3"
    s = str(d)
    assert "PostgreSQL" in s and "16.9" in s
    assert d["aiEngine"]["status"] == "CONFIGURED" and d["aiEngine"]["model"] == "gpt-5.4"
    assert d["renderEngine"]["status"] == "UP" and d["renderEngine"]["version"] == "7.0.2-static" and d["renderEngine"]["fireAsset"] == "READY"


# Auth
def test_auth_flows(user_a):
    email, tok, user = user_a
    assert user["email"] == email
    r = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "x"})
    assert r.status_code == 409
    r = requests.post(f"{API}/auth/register", json={"email": f"t_{uuid.uuid4().hex[:6]}@example.com", "password": "short", "displayName": "x"})
    assert r.status_code == 400
    r = requests.post(f"{API}/auth/login", json={"email": email, "password": "wrong-pass-1"})
    assert r.status_code == 401
    r = requests.post(f"{API}/auth/login", json={"email": email, "password": "Passw0rd-123"})
    assert r.status_code == 200 and r.json()["token"]
    r = requests.get(f"{API}/auth/me", headers=H(tok))
    assert r.status_code == 200 and r.json()["email"] == email
    assert requests.get(f"{API}/auth/me").status_code == 401
    assert requests.get(f"{API}/projects").status_code == 401
    assert requests.get(f"{API}/projects", headers=H("garbage.token.x")).status_code == 401


def test_demo_login():
    r = requests.post(f"{API}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo-pass-2026"})
    assert r.status_code == 200
    assert r.json()["user"]["displayName"] == "Demo Editor"


# Projects
def test_project_defaults_and_tracks(user_a, project):
    _, tok, _ = user_a
    assert project["width"] == 1920 and project["height"] == 1080 and project["frameRate"] == 30
    r = requests.get(f"{API}/projects/{project['id']}/timeline", headers=H(tok))
    tracks = [(t["name"], t["type"]) for t in r.json()["tracks"]]
    assert tracks == [("T1", "TEXT"), ("V2", "OVERLAY"), ("V1", "VIDEO"), ("A1", "AUDIO"), ("A2", "AUDIO")]


def test_project_crud_and_isolation(user_a, user_b):
    _, tok, _ = user_a
    _, tokb, _ = user_b
    r = requests.post(f"{API}/projects", json={"name": "TEST_Crud", "width": 1280, "height": 720, "frameRate": 24}, headers=H(tok))
    assert r.status_code == 201
    pid = r.json()["id"]
    assert any(p["id"] == pid for p in requests.get(f"{API}/projects", headers=H(tok)).json())
    assert requests.get(f"{API}/projects/{pid}", headers=H(tok)).json()["name"] == "TEST_Crud"
    r = requests.put(f"{API}/projects/{pid}", json={"name": "TEST_Crud2", "description": "d"}, headers=H(tok))
    assert r.status_code == 200, r.text
    assert requests.get(f"{API}/projects/{pid}", headers=H(tok)).json()["name"] == "TEST_Crud2"
    # isolation
    assert requests.get(f"{API}/projects/{pid}", headers=H(tokb)).status_code == 404
    assert requests.put(f"{API}/projects/{pid}", json={"name": "hack"}, headers=H(tokb)).status_code == 404
    assert requests.delete(f"{API}/projects/{pid}", headers=H(tokb)).status_code == 404
    assert requests.get(f"{API}/projects/{pid}/timeline", headers=H(tokb)).status_code == 404
    assert not any(p["id"] == pid for p in requests.get(f"{API}/projects", headers=H(tokb)).json())
    # validation
    assert requests.post(f"{API}/projects", json={"name": ""}, headers=H(tok)).status_code == 400
    assert requests.get(f"{API}/projects/not-a-uuid", headers=H(tok)).status_code == 400
    assert requests.delete(f"{API}/projects/{pid}", headers=H(tok)).status_code == 204
    assert requests.get(f"{API}/projects/{pid}", headers=H(tok)).status_code == 404


# Media
def test_media_upload_list_stream(user_a, user_b, project, media):
    _, tok, _ = user_a
    _, tokb, _ = user_b
    pid = project["id"]
    assert media["durationMs"] == 6000 and media["contentType"] == "video/mp4"
    lst = requests.get(f"{API}/projects/{pid}/media", headers=H(tok)).json()
    assert any(m["id"] == media["id"] for m in lst)
    r = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("x.txt", b"hello", "text/plain")})
    assert r.status_code == 400
    r = requests.post(f"{API}/projects/{pid}/media", headers=H(tokb), files={"file": ("x.mp4", b"abc", "video/mp4")})
    assert r.status_code == 404
    r = requests.get(f"{API}/projects/{pid}/media/{media['id']}/stream-url", headers=H(tok))
    assert r.status_code == 200
    url = r.json()["url"]
    assert url.startswith(f"/api/media/{media['id']}/stream?st=")
    full = requests.get(BASE_URL + url)
    assert full.status_code == 200 and len(full.content) == os.path.getsize(FIXTURE)
    rng = requests.get(BASE_URL + url, headers={"Range": "bytes=0-99"})
    assert rng.status_code == 206 and len(rng.content) == 100
    assert requests.get(f"{API}/media/{media['id']}/stream").status_code == 404
    assert requests.get(f"{API}/media/{media['id']}/stream?st=bad").status_code == 404
    assert requests.get(f"{API}/projects/{pid}/media/{media['id']}/stream-url", headers=H(tokb)).status_code == 404


# Timeline
def test_timeline_clips(user_a, project, media):
    _, tok, _ = user_a
    pid = project["id"]
    t = _tracks(tok, pid)
    r1 = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": media["id"]}, headers=H(tok))
    assert r1.status_code == 201 and r1.json()["startMs"] == 0
    r2 = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": media["id"]}, headers=H(tok))
    assert r2.status_code == 201 and r2.json()["startMs"] == 6000
    r = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V2"]["id"], "videoId": media["id"], "startMs": 1500}, headers=H(tok))
    assert r.status_code == 201 and r.json()["startMs"] == 1500
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["T1"]["id"], "videoId": media["id"]}, headers=H(tok)).status_code == 400
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": media["id"], "startMs": -5}, headers=H(tok)).status_code == 400
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"]}, headers=H(tok)).status_code == 400
    tl = requests.get(f"{API}/projects/{pid}/timeline", headers=H(tok)).json()
    assert tl["durationMs"] == 12000
    # audio on video track
    with open(FIXTURE, "rb") as fh:
        a = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("a.mp3", fh, "audio/mpeg")}, data={"durationMs": "3000"}).json()
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": a["id"]}, headers=H(tok)).status_code == 400
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["A1"]["id"], "videoId": a["id"]}, headers=H(tok)).status_code == 201
    # no duration media
    with open(FIXTURE, "rb") as fh:
        nd = requests.post(f"{API}/projects/{pid}/media", headers=H(tok), files={"file": ("nd.mp4", fh, "video/mp4")}).json()
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": nd["id"]}, headers=H(tok)).status_code == 400
    # lock / mute
    r = requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"locked": True, "muted": True}, headers=H(tok))
    assert r.status_code == 200 and r.json()["locked"] and r.json()["muted"]
    assert _tracks(tok, pid)["V1"]["locked"] is True
    assert requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": media["id"]}, headers=H(tok)).status_code == 409
    assert requests.delete(f"{API}/projects/{pid}/timeline/clips/{r1.json()['id']}", headers=H(tok)).status_code == 409
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V1']['id']}", json={"locked": False}, headers=H(tok))
    assert _tracks(tok, pid)["V1"]["muted"] is True  # partial patch keeps muted
    assert requests.delete(f"{API}/projects/{pid}/timeline/clips/{r1.json()['id']}", headers=H(tok)).status_code == 204
    assert len(_tracks(tok, pid)["V1"]["clips"]) == 1
    # delete audio media removes its clip
    assert requests.delete(f"{API}/projects/{pid}/media/{a['id']}", headers=H(tok)).status_code == 204
    assert len(_tracks(tok, pid)["A1"]["clips"]) == 0
    requests.delete(f"{API}/projects/{pid}/media/{nd['id']}", headers=H(tok))


# Commands, versions, effects
def test_commands(user_a, user_b, project):
    _, tok, _ = user_a
    _, tokb, _ = user_b
    pid = project["id"]
    r = requests.post(f"{API}/projects/{pid}/commands", json={"text": "TEST_ trim the intro"}, headers=H(tok))
    assert r.status_code == 201
    d = r.json()
    # Milestone 2: commands are interpreted by AI (unsupported request -> UNSUPPORTED)
    assert d["status"] in ("APPLIED", "UNSUPPORTED", "FAILED") and d["statusMessage"]
    assert any(c["id"] == d["id"] for c in requests.get(f"{API}/projects/{pid}/commands", headers=H(tok)).json())
    assert requests.post(f"{API}/projects/{pid}/commands", json={"text": ""}, headers=H(tok)).status_code == 400
    assert requests.get(f"{API}/projects/{pid}/commands", headers=H(tokb)).status_code == 404


def test_versions(user_a, project):
    _, tok, _ = user_a
    pid = project["id"]
    v1 = requests.post(f"{API}/projects/{pid}/versions", json={}, headers=H(tok))
    assert v1.status_code in (200, 201), v1.text
    v2 = requests.post(f"{API}/projects/{pid}/versions", json={}, headers=H(tok))
    assert v2.json()["versionNumber"] == v1.json()["versionNumber"] + 1
    lst = requests.get(f"{API}/projects/{pid}/versions", headers=H(tok)).json()
    nums = [v["versionNumber"] for v in lst]
    assert nums == sorted(nums, reverse=True)


def test_effects_catalog(user_a):
    _, tok, _ = user_a
    r = requests.get(f"{API}/effects/catalog", headers=H(tok))
    assert r.status_code == 200
    d = r.json()
    assert len(d) == 10
    assert [e["type"] for e in d if e["available"]] == ["overlay.fire"]
