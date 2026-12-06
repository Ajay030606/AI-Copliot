# Edge cases: auth isolation, input validation, stale proposals, model selection, sonnet model, rules engine phrasing
import uuid
import requests
import pytest
from conftest import BASE


def test_models_endpoint(session):
    r = session.get(f"{BASE}/ai/models")
    assert r.status_code == 200, r.text
    s = str(r.json())
    for m in ("claude-opus-5-5", "claude-sonnet-5-5", "gpt-6-luna", "rules"):
        assert m in s, r.json()
    print(r.json())


def test_empty_and_long_text(one_clip):
    p, _ = one_clip
    r = p.s.post(f"{BASE}/projects/{p.pid}/commands", json={"text": "   "})
    assert r.status_code == 400, r.text
    r = p.s.post(f"{BASE}/projects/{p.pid}/commands", json={"text": "x" * 2001})
    assert r.status_code == 400, r.text


def test_other_user_cannot_approve(one_clip):
    p, c = one_clip
    r = p.propose("Delete the selected clip", c["id"], model="rules")
    assert r["status"] == "PROPOSED"
    s2 = requests.Session()
    t = s2.post(f"{BASE}/auth/register", json={"email": f"test_ai_{uuid.uuid4().hex[:8]}@example.com", "password": "Passw0rd!x", "displayName": "TEST_x"}).json()["token"]
    s2.headers["Authorization"] = f"Bearer {t}"
    a = s2.post(f"{BASE}/projects/{p.pid}/commands/{r['id']}/approve")
    assert a.status_code in (403, 404), a.text
    assert len(p.clips("V1")) == 1
    # unknown command id
    assert p.s.post(f"{BASE}/projects/{p.pid}/commands/{uuid.uuid4()}/approve").status_code == 404


def test_stale_proposal_fails_cleanly(one_clip):
    p, c = one_clip
    r1 = p.propose("Trim this clip from 1 to 5 seconds", c["id"], model="rules")
    p.run("Delete the selected clip", c["id"], model="rules")
    a = p.approve(r1["id"])
    assert a.status_code == 200, a.text
    assert a.json()["status"] == "FAILED", a.json()
    assert p.clips("V1") == []


def test_selected_clip_from_other_project(one_clip, session):
    p, c = one_clip
    r = session.post(f"{BASE}/projects", json={"name": "TEST_ai2", "width": 1920, "height": 1080, "frameRate": 30})
    pid2 = r.json()["id"]
    session.created_projects.append(pid2)
    r = session.post(f"{BASE}/projects/{pid2}/commands", json={"text": "Delete the selected clip", "selectedClipId": c["id"], "model": "rules"})
    assert r.status_code in (200, 201, 400, 404), r.text
    if r.status_code in (200, 201):
        assert r.json()["status"] != "PROPOSED", r.json()
    assert len(p.clips("V1")) == 1


def test_unknown_model_falls_back(one_clip):
    p, c = one_clip
    r = p.propose("Trim this clip from 1 to 5 seconds", c["id"], model="bogus-model")
    assert r["status"] == "PROPOSED", r
    print("engine for bogus model:", r["engine"])


def test_sonnet_model(one_clip):
    p, c = one_clip
    r = p.propose("Make this clip half speed", c["id"], model="claude-sonnet-5-5")
    assert r["status"] == "PROPOSED" and r["engine"] == "claude-sonnet-5-5", r
    p.approve(r["id"])
    v = p.clips("V1")[0]
    assert v["speed"] == 0.5 and v["durationMs"] == 12000, v


def test_rules_other_phrasings(one_clip):
    p, c = one_clip
    m2 = p.upload("sample2.mp4", "video/mp4")
    c2 = p.add_clip("V1", m2, 6000)
    p.run("Apply a cross dissolve", c2["id"], model="rules")
    p.run("Make this clip twice as fast", c["id"], model="rules")
    p.run("Make this clip black and white", c["id"], model="rules")
    p.run("Mute the original audio", model="rules")
    v = p.clips("V1")
    assert v[0]["speed"] == 2 and "bw" in [e["kind"] for e in v[0]["effects"]]
    assert p.track("A1")["muted"]
    r = p.propose("Trim this clip", c["id"], model="rules")
    assert r["status"] == "NEEDS_CLARIFICATION", r


def test_speed_beyond_source_on_trim_start(one_clip):
    p, c = one_clip
    r = p.propose("Trim 10 seconds from the start of this clip", c["id"], model="rules")
    assert r["status"] != "PROPOSED" or p.approve(r["id"]).json()["status"] == "FAILED", r
    assert p.clips("V1")[0]["durationMs"] == 6000


def test_text_overlap_t1(one_clip):
    p, _ = one_clip
    p.run("Add the title HELLO at the beginning", model="rules")
    r = p.propose("Add the title WORLD at the beginning", model="rules")
    t1 = p.clips("T1")
    print("second title:", r["status"], r["statusMessage"], [(x["startMs"], x["durationMs"], x["layer"]) for x in t1])
    if r["status"] == "PROPOSED":
        p.approve(r["id"])
        t1 = p.clips("T1")
        print("after approve:", [(x["startMs"], x["durationMs"], x["layer"]) for x in t1])
        rng = sorted((x["startMs"], x["startMs"] + x["durationMs"]) for x in t1)
        assert all(rng[i][1] <= rng[i + 1][0] for i in range(len(rng) - 1)), rng
