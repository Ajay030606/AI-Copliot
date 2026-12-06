# Shared fixtures for AI command assistant tests (Spring Boot backend via public URL)
import os
import uuid
import pytest
import requests

def _base():
    url = os.environ.get("REACT_APP_BACKEND_URL")
    if not url:
        for line in open("/app/frontend/.env"):
            if line.startswith("REACT_APP_BACKEND_URL="):
                url = line.split("=", 1)[1].strip()
    return url.rstrip("/") + "/api"

BASE = _base()
FIX = "/app/tests/fixtures"
FAST_MODEL = os.environ.get("AI_TEST_MODEL", "gpt-6-luna")


class Proj:
    def __init__(self, s, pid):
        self.s, self.pid = s, pid

    def tl(self):
        r = self.s.get(f"{BASE}/projects/{self.pid}/timeline")
        assert r.status_code == 200, r.text
        return r.json()

    def track(self, name):
        return next(t for t in self.tl()["tracks"] if t["name"] == name)

    def clips(self, name):
        return sorted(self.track(name)["clips"], key=lambda c: c["startMs"])

    def upload(self, fname, mime):
        with open(f"{FIX}/{fname}", "rb") as f:
            r = self.s.post(f"{BASE}/projects/{self.pid}/media", files={"file": (fname, f, mime)})
        assert r.status_code in (200, 201), r.text
        return r.json()

    def add_clip(self, track, media, start=None):
        body = {"trackId": self.track(track)["id"], "videoId": media["id"]}
        if start is not None:
            body["startMs"] = start
        r = self.s.post(f"{BASE}/projects/{self.pid}/timeline/clips", json=body)
        assert r.status_code in (200, 201), r.text
        return r.json()

    def propose(self, text, sel=None, model=FAST_MODEL):
        r = self.s.post(f"{BASE}/projects/{self.pid}/commands", json={"text": text, "selectedClipId": sel, "model": model})
        assert r.status_code in (200, 201), r.text
        return r.json()

    def approve(self, cid):
        return self.s.post(f"{BASE}/projects/{self.pid}/commands/{cid}/approve")

    def run(self, text, sel=None, model=FAST_MODEL, retries=1):
        """Propose + approve; retries once on non-PROPOSED (LLM nondeterminism)."""
        for i in range(retries + 1):
            p = self.propose(text, sel, model)
            if p["status"] == "PROPOSED":
                a = self.approve(p["id"])
                assert a.status_code == 200, a.text
                aj = a.json()
                assert aj["status"] == "APPLIED", f"{text}: {aj}"
                return aj
        pytest.fail(f"{text!r} ({model}) -> {p['status']}: {p.get('statusMessage')} engine={p.get('engine')}")


@pytest.fixture(scope="session")
def session():
    s = requests.Session()
    email = f"test_ai_{uuid.uuid4().hex[:8]}@example.com"
    r = s.post(f"{BASE}/auth/register", json={"email": email, "password": "Passw0rd!x", "displayName": "TEST_AI"})
    assert r.status_code in (200, 201), r.text
    s.headers["Authorization"] = f"Bearer {r.json()['token']}"
    s.created_projects = []
    yield s
    for pid in s.created_projects:
        s.delete(f"{BASE}/projects/{pid}")


@pytest.fixture
def proj(session):
    r = session.post(f"{BASE}/projects", json={"name": "TEST_ai", "width": 1920, "height": 1080, "frameRate": 30})
    assert r.status_code in (200, 201), r.text
    pid = r.json()["id"]
    session.created_projects.append(pid)
    return Proj(session, pid)


@pytest.fixture
def one_clip(proj):
    m = proj.upload("sample.mp4", "video/mp4")
    c = proj.add_clip("V1", m)
    proj.media = m
    return proj, c
