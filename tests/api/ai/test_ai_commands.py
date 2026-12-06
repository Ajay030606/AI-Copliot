# AI command assistant: propose/approve/reject, 10 required commands, other ops, ambiguity, validation, follow-ups, undo/redo, rules, manual edits
import pytest
from conftest import BASE, FAST_MODEL


def fx_kinds(c):
    return [e["kind"] for e in c.get("effects", [])]


# ---- Propose / approve / reject lifecycle ----
class TestLifecycle:
    def test_propose_does_not_change_timeline(self, one_clip):
        p, c = one_clip
        before = p.clips("V1")
        r = p.propose("Trim this clip from 1 to 5 seconds", c["id"])
        assert r["status"] == "PROPOSED", r
        assert r["operations"] and r["operations"][0]["operation"]
        assert r["operations"][0]["description"]
        assert p.clips("V1") == before

    def test_approve_twice_409_and_reject(self, one_clip):
        p, c = one_clip
        r = p.propose("Trim this clip from 1 to 5 seconds", c["id"])
        assert r["status"] == "PROPOSED", r
        a = p.approve(r["id"])
        assert a.status_code == 200 and a.json()["status"] == "APPLIED"
        v = p.clips("V1")[0]
        assert v["sourceInMs"] == 1000 and v["durationMs"] == 4000, v
        assert p.approve(r["id"]).status_code == 409
        r2 = p.propose("Delete the selected clip", c["id"])
        assert r2["status"] == "PROPOSED", r2
        before = p.clips("V1")
        j = p.s.post(f"{BASE}/projects/{p.pid}/commands/{r2['id']}/reject")
        assert j.status_code == 200 and j.json()["status"] == "REJECTED"
        assert p.clips("V1") == before
        assert p.s.post(f"{BASE}/projects/{p.pid}/commands/{r2['id']}/approve").status_code == 409


# ---- The 10 required commands ----
class TestRequired:
    def test_split_merge_move_delete(self, one_clip):
        p, c = one_clip
        p.run("Split the selected clip at 3 seconds", c["id"])
        v = p.clips("V1")
        assert len(v) == 2 and v[0]["durationMs"] == 3000 and v[1]["startMs"] == 3000, v
        p.run("Merge the first two clips")
        v = p.clips("V1")
        assert len(v) == 1 and v[0]["durationMs"] == 6000, v
        p.run("Move this clip to 10 seconds", v[0]["id"])
        v = p.clips("V1")
        assert v[0]["startMs"] == 10000, v
        p.run("Delete the selected clip", v[0]["id"])
        assert p.clips("V1") == []

    def test_merge_different_sources_refused(self, one_clip):
        p, c = one_clip
        m2 = p.upload("sample2.mp4", "video/mp4")
        p.add_clip("V1", m2, 6000)
        before = p.clips("V1")
        r = p.propose("Merge the first two clips")
        assert r["status"] in ("UNSUPPORTED", "FAILED", "NEEDS_CLARIFICATION"), r
        assert r["statusMessage"]
        assert p.clips("V1") == before

    def test_fire_and_opacity_followup(self, one_clip):
        p, c = one_clip
        p.run("Add fire from 2 to 4 seconds")
        v3 = p.clips("V3")
        assert len(v3) == 1 and v3[0]["effectType"] == "overlay.fire", v3
        assert v3[0]["startMs"] == 2000 and v3[0]["durationMs"] == 2000
        p.run("Change the fire opacity to 40%")
        assert abs(p.clips("V3")[0]["opacity"] - 0.4) < 1e-6
        p.run("make it 50% opacity")
        assert abs(p.clips("V3")[0]["opacity"] - 0.5) < 1e-6

    def test_cross_dissolve(self, one_clip):
        p, c = one_clip
        m2 = p.upload("sample2.mp4", "video/mp4")
        c2 = p.add_clip("V1", m2, 6000)
        p.run("Add a fade transition between these clips", c2["id"])
        v = p.clips("V1")
        assert any("dissolve" in k for k in fx_kinds(v[1])) or any(e["type"] == "transition.dissolve" for e in v[1]["effects"]), v[1]["effects"]

    def test_title(self, one_clip):
        p, _ = one_clip
        p.run("Add the title CINEMATIC INTRO at the beginning")
        t1 = p.clips("T1")
        assert len(t1) == 1 and t1[0]["startMs"] == 0, t1
        assert "CINEMATIC INTRO" in str(t1[0]), t1[0]

    def test_music_volume(self, one_clip):
        p, _ = one_clip
        p.upload("music.mp3", "audio/mpeg")
        p.run("Add the uploaded music as background music")
        a2 = p.clips("A2")
        assert len(a2) == 1 and "music" in a2[0]["videoName"], a2
        p.run("Reduce background music volume to 30%")
        assert abs(p.clips("A2")[0]["volume"] - 0.3) < 1e-6


# ---- Other operations ----
class TestOtherOps:
    def test_speed_shifts_later_clips_and_followup(self, one_clip):
        p, c = one_clip
        m2 = p.upload("sample2.mp4", "video/mp4")
        p.add_clip("V1", m2, 6000)
        p.run("Make this clip twice as fast", c["id"])
        v = p.clips("V1")
        assert v[0]["speed"] == 2 and v[0]["durationMs"] == 3000, v[0]
        assert v[1]["startMs"] == 3000, v[1]

    def test_followup_after_selected_edit(self, one_clip):
        p, c = one_clip
        p.run("Make this clip black and white", c["id"])
        p.run("make it twice as fast")
        v = p.clips("V1")[0]
        assert v["speed"] == 2 and "bw" in fx_kinds(v), v

    def test_effects_on_clip(self, one_clip):
        p, c = one_clip
        p.run("Reverse this clip", c["id"])
        p.run("Add a glitch effect to this clip", c["id"])
        p.run("Add glow to this clip", c["id"])
        p.run("Blur this clip", c["id"])
        p.run("Increase brightness by 20% and reduce saturation by 30% on this clip", c["id"])
        v = p.clips("V1")[0]
        assert v["reversed"] is True
        k = fx_kinds(v)
        for want in ("glitch", "glow", "blur"):
            assert want in k, k
        assert "color" in k, k
        p.run("Remove the glow effect from this clip", c["id"])
        assert "glow" not in fx_kinds(p.clips("V1")[0])

    def test_duplicate_and_smoke_position(self, one_clip):
        p, c = one_clip
        p.run("Duplicate this clip", c["id"])
        assert len(p.clips("V1")) == 2
        p.run("Add smoke in the top-right corner from 1 to 3 seconds")
        v3 = p.clips("V3")
        assert v3 and v3[0]["effectType"] == "overlay.smoke", v3
        assert "top-right" in str(v3[0]), v3[0]

    def test_text_updates(self, one_clip):
        p, _ = one_clip
        p.run("Add the title HELLO at the beginning")
        tid = p.clips("T1")[0]["id"]
        p.run("Make the title red, font size 96, at the top, lasting 4 seconds", tid)
        t = p.clips("T1")[0]
        assert t["durationMs"] == 4000, t
        s = str(t).lower()
        assert "96" in s and "top" in s and ("red" in s or "#ff0000" in s or "#f00" in s or "ff" in s), t

    def test_mute_and_audio_fade(self, one_clip):
        p, c = one_clip
        p.run("Mute the original audio")
        assert p.track("A1")["muted"] is True
        assert p.clips("V1")[0]["volume"] == 0
        p.upload("music.mp3", "audio/mpeg")
        p.run("Add the uploaded music as background music")
        p.run("Fade out the music at the end")
        assert any("fade" in k for k in fx_kinds(p.clips("A2")[0])), p.clips("A2")[0]


# ---- Ambiguity / unsupported / validation ----
class TestGuards:
    def test_trim_without_times_clarifies(self, one_clip):
        p, c = one_clip
        r = p.propose("Trim this clip", c["id"])
        assert r["status"] == "NEEDS_CLARIFICATION" and r["statusMessage"], r

    def test_no_selection_clarifies(self, one_clip):
        p, c = one_clip
        m2 = p.upload("sample2.mp4", "video/mp4")
        p.add_clip("V1", m2, 6000)
        r = p.propose("Make this clip twice as fast")
        assert r["status"] == "NEEDS_CLARIFICATION", r

    @pytest.mark.parametrize("text", ["Export the video in 4K", "Track the face and blur it"])
    def test_unsupported(self, one_clip, text):
        p, _ = one_clip
        r = p.propose(text)
        assert r["status"] == "UNSUPPORTED", r

    def test_invalid_timestamps(self, one_clip):
        p, c = one_clip
        before = p.clips("V1")
        r = p.propose("Trim this clip from 2 to 20 seconds", c["id"])
        assert r["status"] in ("FAILED", "NEEDS_CLARIFICATION", "UNSUPPORTED"), r
        assert p.clips("V1") == before

    def test_overlap_v3(self, one_clip):
        p, _ = one_clip
        p.run("Add fire from 2 to 4 seconds")
        r = p.propose("Add smoke from 3 to 5 seconds")
        if r["status"] == "PROPOSED":
            # acceptable only if placed without overlap after approve
            a = p.approve(r["id"]).json()
            v3 = p.clips("V3")
            ranges = sorted((x["startMs"], x["startMs"] + x["durationMs"], x["layer"]) for x in v3)
            pytest.fail(f"overlapping V3 placement accepted: {a['status']} {ranges}")
        assert len(p.clips("V3")) == 1

    def test_locked_track(self, one_clip):
        p, c = one_clip
        tr = p.track("V1")
        assert p.s.patch(f"{BASE}/projects/{p.pid}/timeline/tracks/{tr['id']}", json={"locked": True}).status_code == 200
        before = p.clips("V1")
        r = p.propose("Delete the selected clip", c["id"])
        assert r["status"] in ("FAILED", "NEEDS_CLARIFICATION"), r
        assert p.clips("V1") == before


# ---- Undo / redo ----
class TestHistory:
    def test_undo_redo_speed_volume_effect(self, one_clip):
        p, c = one_clip
        p.run("Make this clip twice as fast", c["id"])
        p.run("Set this clip volume to 50%", c["id"])
        p.run("Add glow to this clip", c["id"])
        v = p.clips("V1")[0]
        assert v["speed"] == 2 and v["volume"] == 0.5 and "glow" in fx_kinds(v)
        u = lambda: p.s.post(f"{BASE}/projects/{p.pid}/history/undo")
        assert u().status_code == 200
        assert "glow" not in fx_kinds(p.clips("V1")[0])
        u(); u()
        v = p.clips("V1")[0]
        assert v["speed"] == 1 and v["volume"] == 1 and v["durationMs"] == 6000, v
        for _ in range(3):
            assert p.s.post(f"{BASE}/projects/{p.pid}/history/redo").status_code == 200
        v = p.clips("V1")[0]
        assert v["speed"] == 2 and v["volume"] == 0.5 and "glow" in fx_kinds(v), v


# ---- Rule-based fallback ----
class TestRules:
    def test_rules_examples(self, one_clip):
        p, c = one_clip
        r = p.propose("Trim this clip from 1 to 5 seconds", c["id"], model="rules")
        assert r["engine"] == "rules" and r["status"] == "PROPOSED", r
        p.approve(r["id"])
        assert p.clips("V1")[0]["sourceInMs"] == 1000
        p.run("Split the selected clip at 2 seconds", c["id"], model="rules")
        assert len(p.clips("V1")) == 2
        p.run("Merge the first two clips", model="rules")
        assert len(p.clips("V1")) == 1
        p.run("Add fire from 2 to 4 seconds", model="rules")
        p.run("Change the fire opacity to 40%", model="rules")
        assert abs(p.clips("V3")[0]["opacity"] - 0.4) < 1e-6
        p.run("Add the title CINEMATIC INTRO at the beginning", model="rules")
        assert len(p.clips("T1")) == 1
        p.upload("music.mp3", "audio/mpeg")
        p.run("Add the uploaded music as background music", model="rules")
        p.run("Reduce background music volume to 30%", model="rules")
        assert abs(p.clips("A2")[0]["volume"] - 0.3) < 1e-6
        cid = p.clips("V1")[0]["id"]
        p.run("Move this clip to 10 seconds", cid, model="rules")
        assert p.clips("V1")[0]["startMs"] == 10000
        p.run("Delete the selected clip", cid, model="rules")
        assert p.clips("V1") == []

    def test_rules_unsupported(self, one_clip):
        p, _ = one_clip
        r = p.propose("Export the video in 4K", model="rules")
        assert r["status"] in ("UNSUPPORTED", "NEEDS_CLARIFICATION") and r["engine"] == "rules", r


# ---- Default model (Claude Opus) smoke ----
class TestDefaultModel:
    def test_default_model_trim(self, one_clip):
        p, c = one_clip
        r = p.propose("Trim this clip from 1 to 5 seconds", c["id"], model=None)
        assert r["status"] == "PROPOSED", r
        assert "rules" not in r["engine"], r["engine"]
        p.approve(r["id"])
        v = p.clips("V1")[0]
        assert v["sourceInMs"] == 1000 and v["durationMs"] == 4000


# ---- Manual edits endpoint ----
class TestManualEdits:
    def test_manual_add_effect(self, one_clip):
        p, c = one_clip
        r = p.s.post(f"{BASE}/projects/{p.pid}/edits", json={"operations": [{"operation": "ADD_EFFECT", "effect": "glow", "clip_id": c["id"]}]})
        assert r.status_code == 200, r.text
        assert "tracks" in r.json() or "timeline" in r.json()
        assert "glow" in fx_kinds(p.clips("V1")[0])

    def test_manual_invalid(self, one_clip):
        p, c = one_clip
        r = p.s.post(f"{BASE}/projects/{p.pid}/edits", json={"operations": [{"operation": "EXPLODE", "clip_id": c["id"]}]})
        assert r.status_code == 400, r.text
        r = p.s.post(f"{BASE}/projects/{p.pid}/edits", json={"operations": [{"operation": "SET_SPEED", "clip_id": c["id"], "speed": 99}]})
        assert r.status_code == 400, r.text
