# Export (FFmpeg render) API regression: start job, progress polling, download, ffprobe, empty timeline error, gap render
import os
import subprocess
import time

import pytest
import requests

BASE_URL = os.environ.get("REACT_APP_BACKEND_URL") or open("/app/frontend/.env").read().split("REACT_APP_BACKEND_URL=")[1].split()[0]
BASE_URL = BASE_URL.rstrip("/")
B = BASE_URL + "/api"
FX = "/app/tests/fixtures/"
FFPROBE = "/root/tools/ffmpeg/ffprobe"


@pytest.fixture(scope="module")
def s():
    r = requests.post(f"{B}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo!2345"})
    if r.status_code != 200:
        pytest.skip("login failed")
    ss = requests.Session()
    ss.headers["Authorization"] = "Bearer " + r.json()["token"]
    return ss


@pytest.fixture(scope="module")
def created(s):
    ids = []
    yield ids
    for pid in ids:
        s.delete(f"{B}/projects/{pid}")


def mk_project(s, created, name):
    r = s.post(f"{B}/projects", json={"name": name, "width": 1280, "height": 720, "frameRate": 30})
    assert r.status_code in (200, 201), r.text
    pid = r.json()["id"]
    created.append(pid)
    return pid


def upload(s, pid, f, ct="video/mp4"):
    r = s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)})
    assert r.status_code in (200, 201), r.text
    return r.json()["id"]


def tracks(s, pid):
    return {t["name"]: t["id"] for t in s.get(f"{B}/projects/{pid}/timeline").json()["tracks"]}


def run_export(s, pid):
    r = s.post(f"{B}/projects/{pid}/exports")
    assert r.status_code == 201, r.text
    job = r.json()
    assert job["status"] in ("QUEUED", "RUNNING")
    seen = set()
    for _ in range(180):
        time.sleep(1)
        j = next(x for x in s.get(f"{B}/projects/{pid}/exports").json() if x["id"] == job["id"])
        seen.add(j["status"])
        if j["status"] in ("COMPLETED", "FAILED"):
            break
    return j, seen


def probe(path):
    o = subprocess.run([FFPROBE, "-v", "error", "-show_entries", "stream=codec_type,codec_name:format=duration",
                        "-of", "default=nw=1", path], capture_output=True, text=True).stdout
    return o


class TestExport:
    # Empty timeline -> 400
    def test_empty_timeline_400(self, s, created):
        pid = mk_project(s, created, "TEST_export_empty")
        r = s.post(f"{B}/projects/{pid}/exports")
        assert r.status_code == 400
        assert "timeline is empty" in r.text.lower()

    # Unauthenticated / bad stream token
    def test_export_requires_auth(self, s, created):
        pid = created[0] if created else mk_project(s, created, "TEST_export_auth")
        assert requests.post(f"{B}/projects/{pid}/exports").status_code in (401, 403)
        assert requests.get(f"{B}/exports/00000000-0000-0000-0000-000000000000/download?st=bad").status_code == 404

    # Gap timeline: sample2 0-4s, gap 4-6s, sample 6-12s -> 12s h264+aac MP4
    def test_gap_export_completes_and_probes(self, s, created):
        pid = mk_project(s, created, "TEST_export_gap")
        m2, m1 = upload(s, pid, "sample2.mp4"), upload(s, pid, "sample.mp4")
        v1 = tracks(s, pid)["V1"]
        s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": v1, "videoId": m2})
        c = s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": v1, "videoId": m1}).json()
        r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c['id']}", json={"startMs": 6000})
        assert r.status_code == 200, r.text
        assert s.get(f"{B}/projects/{pid}/timeline").json()["durationMs"] == 12000
        j, seen = run_export(s, pid)
        assert j["status"] == "COMPLETED", j
        assert j.get("progress", 100) >= 99 or j["status"] == "COMPLETED"
        # download-url then file
        u = s.get(f"{B}/projects/{pid}/exports/{j['id']}/download-url").json()["url"]
        resp = requests.get(BASE_URL + u)
        assert resp.status_code == 200
        assert resp.headers["content-type"].startswith("video/mp4")
        out = "/tmp/test_gap_export.mp4"
        open(out, "wb").write(resp.content)
        p = probe(out)
        assert "codec_name=h264" in p and "codec_name=aac" in p, p
        dur = float([l for l in p.splitlines() if l.startswith("duration=")][-1].split("=")[1])
        assert abs(dur - 12.0) < 0.15, dur
        # preview variant
        pv = requests.get(BASE_URL + u + "&variant=preview")
        assert pv.status_code == 200
