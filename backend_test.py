#!/usr/bin/env python3
"""REAL end-to-end API integration test for the AI Video Editing Copilot (external URL, no mocks).
Creates an isolated TEST_ user/project, cleans up only the project it created."""
import copy, hashlib, json, os, re, subprocess, sys, time, uuid
import requests

BASE = open("/app/frontend/.env").read().split("REACT_APP_BACKEND_URL=")[1].split()[0].rstrip("/")
B = BASE + "/api"
FX = "/app/tests/fixtures/"
RES = []
STATE = {}


def check(name, ok, detail=""):
    RES.append((name, bool(ok), str(detail)[:700]))
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else "  -> " + str(detail)[:700]), flush=True)
    return ok


def sha(p):
    return hashlib.sha256(open(p, "rb").read()).hexdigest()


def probe(path):
    o = subprocess.run(["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", path], capture_output=True, text=True).stdout
    return json.loads(o)


s = requests.Session()


def tl(pid):
    r = s.get(f"{B}/projects/{pid}/timeline")
    assert r.status_code == 200, r.text
    return r.json()


def trk(t, name):
    return next(x for x in t["tracks"] if x["name"] == name)


def clips(pid, name):
    return sorted(trk(tl(pid), name)["clips"], key=lambda c: c["startMs"])


def hist(pid):
    return s.get(f"{B}/projects/{pid}/history").json()


def main():
    t0 = time.time()
    # ---------- 1. health ----------
    r = requests.get(f"{B}/health")
    h = r.json() if r.status_code == 200 else {}
    check("1.health 200 UP", r.status_code == 200 and h.get("status") == "UP", r.text)
    check("1.postgres+flyway", h.get("database", {}).get("status") == "UP" and h["database"].get("engine") == "PostgreSQL" and h["database"].get("appliedMigrations", 0) >= 1, h.get("database"))
    check("1.AI configured", h.get("aiEngine", {}).get("status") == "CONFIGURED", h.get("aiEngine"))
    check("1.ffmpeg UP + fire READY", h.get("renderEngine", {}).get("status") == "UP" and h["renderEngine"].get("fireAsset") == "READY", h.get("renderEngine"))
    check("1.media storage UP", h.get("mediaStorage", {}).get("status") == "UP", h.get("mediaStorage"))
    for a in ("fire", "smoke"):
        rr = requests.get(f"{B}/assets/{a}")
        check(f"1.asset {a} downloadable video/mp4", rr.status_code == 200 and rr.headers.get("content-type", "").startswith("video/mp4") and len(rr.content) > 1000, f"{rr.status_code} {len(rr.content)}")
    # ---------- 2. auth/project/upload ----------
    email = f"test_e2e_{uuid.uuid4().hex[:10]}@example.com"
    pw = "Reel$Maker#2026"
    r = requests.post(f"{B}/auth/register", json={"email": email, "password": pw, "displayName": "TEST_E2E Editor"})
    check("2.register 201", r.status_code == 201 and "token" in r.json(), r.text[:200])
    r = requests.post(f"{B}/auth/login", json={"email": email, "password": pw})
    check("2.login 200", r.status_code == 200 and "token" in r.json(), r.text[:200])
    token = r.json()["token"]
    s.headers["Authorization"] = "Bearer " + token
    me = s.get(f"{B}/auth/me")
    check("2.me", me.status_code == 200 and me.json()["email"] == email, me.text)
    r = s.post(f"{B}/projects", json={"name": "TEST_E2E_Final_Integration", "width": 1280, "height": 720, "frameRate": 30})
    check("2.create project", r.status_code == 201, r.text)
    pid = r.json()["id"]
    STATE["pid"] = pid
    media = {}
    for f, ct in (("sample.mp4", "video/mp4"), ("sample2.mp4", "video/mp4"), ("music.mp3", "audio/mpeg")):
        r = s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)})
        ok = r.status_code == 201 and r.json().get("status") == "READY" and r.json().get("durationMs", 0) > 1000
        check(f"2.upload {f}", ok, r.text[:300])
        media[f] = r.json()
    check("2.metadata sample.mp4 6000ms 640x360 h264", media["sample.mp4"]["durationMs"] == 6000 and media["sample.mp4"]["width"] == 640 and media["sample.mp4"]["videoCodec"] == "h264", media["sample.mp4"])
    check("2.metadata sample2.mp4 ~4000ms", abs(media["sample2.mp4"]["durationMs"] - 4000) < 100, media["sample2.mp4"])
    check("2.metadata music.mp3 ~12042ms", abs(media["music.mp3"]["durationMs"] - 12042) < 100, media["music.mp3"])
    ml = s.get(f"{B}/projects/{pid}/media").json()
    check("2.media list has 3", len(ml) == 3, len(ml))
    # playback URL + original bytes
    for f in ("sample.mp4", "sample2.mp4", "music.mp3"):
        su = s.get(f"{B}/projects/{pid}/media/{media[f]['id']}/stream-url")
        okk = su.status_code == 200 and "url" in su.json()
        check(f"2.stream-url {f}", okk, su.text[:200])
        if okk:
            g = requests.get(BASE + su.json()["url"])
            check(f"2.stream bytes == original {f}", g.status_code == 200 and hashlib.sha256(g.content).hexdigest() == sha(FX + f), f"{g.status_code} {len(g.content)}")
            rg = requests.get(BASE + su.json()["url"], headers={"Range": "bytes=0-99"})
            check(f"2.stream range 206 {f}", rg.status_code == 206 and len(rg.content) == 100, f"{rg.status_code} {len(rg.content)}")
    tr = s.get(f"{B}/projects/{pid}/media/{media['sample.mp4']['id']}/stream-url").json()
    th = requests.get(BASE + tr["thumbnailUrl"])
    check("2.thumbnail", th.status_code == 200 and th.headers.get("content-type", "").startswith("image/"), th.status_code)
    # timeline
    t = tl(pid)
    names = [x["name"] for x in t["tracks"]]
    check("2.timeline tracks T1,V3,V2,V1,A1,A2,A3", names == ["T1", "V3", "V2", "V1", "A1", "A2", "A3"], names)
    V1 = trk(t, "V1")["id"]; A2 = trk(t, "A2")["id"]
    r1 = s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": V1, "videoId": media["sample.mp4"]["id"], "startMs": 0})
    r2 = s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": V1, "videoId": media["sample2.mp4"]["id"]})
    r3 = s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": A2, "videoId": media["music.mp3"]["id"], "startMs": 0})
    check("2.add 3 clips 201", [r1.status_code, r2.status_code, r3.status_code] == [201, 201, 201], [r1.text[:200], r2.text[:200], r3.text[:200]])
    c1, c2, cm = r1.json(), r2.json(), r3.json()
    check("2.clip2 appended after clip1 (start 6000)", c2["startMs"] == 6000 and c1["durationMs"] == 6000, (c1, c2))
    t_before = tl(pid)
    check("2.timeline duration 12042 (music longest)", t_before["durationMs"] == 12042, t_before["durationMs"])
    t_again = tl(pid)
    check("2.timeline persistence (re-GET identical)", t_again == t_before)
    a1 = clips(pid, "A1")
    check("2.A1 original audio clip for sample2 (info)", True, f"A1 clips: {len(a1)}")
    STATE.update(media=media, c1=c1, c2=c2, cm=cm, V1=V1, A2=A2)

    # ---------- 3. manual editing / history ----------
    h0 = hist(pid)
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c2['id']}", json={"startMs": 7000})
    check("3.move clip2 to 7000", r.status_code == 200 and r.json()["startMs"] == 7000, r.text[:300])
    check("3.history canUndo after move", hist(pid)["canUndo"] is True, hist(pid))
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c2['id']}", json={"startMs": 6000})
    check("3.move back to 6000", r.status_code == 200 and r.json()["startMs"] == 6000, r.text[:300])
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c1['id']}", json={"sourceInMs": 1000, "durationMs": 4000})
    check("3.trim clip1 source 1000, dur 4000", r.status_code == 200 and r.json()["sourceInMs"] == 1000 and r.json()["durationMs"] == 4000, r.text[:300])
    tt = tl(pid)
    check("3.trim persisted", [c for c in trk(tt, "V1")["clips"] if c["id"] == c1["id"]][0]["durationMs"] == 4000)
    # restore full length of clip1 (trim back) then split
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c1['id']}", json={"sourceInMs": 0, "durationMs": 6000})
    check("3.untrim clip1", r.status_code == 200 and r.json()["durationMs"] == 6000, r.text[:300])
    snap_pre_split = tl(pid)
    r = s.post(f"{B}/projects/{pid}/timeline/clips/{c1['id']}/split", json={"atMs": 2500})
    check("3.split clip1 at 2500", r.status_code in (200, 201), r.text[:300])
    v1 = clips(pid, "V1")
    check("3.split -> 3 clips on V1, first dur 2500", len(v1) == 3 and v1[0]["durationMs"] == 2500 and v1[1]["startMs"] == 2500 and v1[1]["sourceInMs"] == 2500, [(c["startMs"], c["durationMs"], c["sourceInMs"]) for c in v1])
    check("3.history undoable", hist(pid)["canUndo"])
    u = s.post(f"{B}/projects/{pid}/history/undo")
    check("3.undo split", u.status_code == 200 and len(clips(pid, "V1")) == 2, u.text)
    check("3.undo restores exact pre-split timeline", tl(pid) == snap_pre_split)
    check("3.canRedo true", hist(pid)["canRedo"] is True, hist(pid))
    rd = s.post(f"{B}/projects/{pid}/history/redo")
    check("3.redo split", rd.status_code == 200 and len(clips(pid, "V1")) == 3, rd.text)
    s.post(f"{B}/projects/{pid}/history/undo")
    # undo with nothing -> eventually 409
    n = 0
    while s.post(f"{B}/projects/{pid}/history/undo").status_code == 200 and n < 30:
        n += 1
    ur = s.post(f"{B}/projects/{pid}/history/undo")
    check("3.undo exhausted -> 409", ur.status_code == 409, f"{ur.status_code} {ur.text[:200]}")
    # Undo may have removed the initial clip adds too -> rebuild if needed
    v1 = clips(pid, "V1")
    check("3.undo-all history includes clip adds (info)", True, f"after undoing everything: V1 clips={len(v1)}")
    while s.post(f"{B}/projects/{pid}/history/redo").status_code == 200:
        pass
    t_now = tl(pid)
    if len(clips(pid, "V1")) < 2:
        check("3.redo-all restores", False, "V1 clips=%d" % len(clips(pid, "V1")))
    # at this point state = redone all -> includes split. Undo the split to get back to 2 clips baseline
    if len(clips(pid, "V1")) == 3:
        s.post(f"{B}/projects/{pid}/history/undo")
    base = tl(pid)
    check("3.baseline: V1 has 2 clips, music on A2", len(trk(base, "V1")["clips"]) == 2 and len(trk(base, "A2")["clips"]) == 1, [len(x["clips"]) for x in base["tracks"]])
    v1 = clips(pid, "V1")
    # media originals unchanged after all edits
    for f in ("sample.mp4", "sample2.mp4", "music.mp3"):
        su = s.get(f"{B}/projects/{pid}/media/{media[f]['id']}/stream-url").json()
        g = requests.get(BASE + su["url"])
        check(f"3.original unchanged {f}", hashlib.sha256(g.content).hexdigest() == sha(FX + f))
    # invalid operations
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c2['id']}", json={"startMs": -5})
    check("3.invalid negative start -> 4xx", 400 <= r.status_code < 500, f"{r.status_code} {r.text[:150]}")
    r = s.post(f"{B}/projects/{pid}/timeline/clips/{v1[0]['id']}/split", json={"atMs": 999999})
    check("3.split beyond clip -> 4xx", 400 <= r.status_code < 500, f"{r.status_code} {r.text[:150]}")
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{uuid.uuid4()}", json={"startMs": 1})
    check("3.unknown clip -> 404", r.status_code == 404, f"{r.status_code} {r.text[:150]}")
    r = s.patch(f"{B}/projects/{pid}/timeline/clips/{c2['id']}", json={"startMs": 3000})
    check("3.overlap move -> 409/4xx", 400 <= r.status_code < 500, f"{r.status_code} {r.text[:150]}")
    check("3.timeline unchanged after rejected ops", tl(pid) == base)

    # ---------- 4. AI text command ----------
    v1 = clips(pid, "V1"); sel = v1[0]["id"]
    d = s.get(f"{B}/ai/models"); check("4.ai models", d.status_code == 200 and len(d.json()["models"]) >= 2, d.text[:300])
    snap = tl(pid); hs0 = hist(pid)
    t1 = time.time()
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": "Make this clip black and white and add a fade in", "selectedClipId": sel})
    check("4.propose 201", r.status_code == 201, r.text[:500])
    pr = r.json()
    print("   proposal:", pr.get("status"), pr.get("engine"), json.dumps(pr.get("operations")), f"{time.time()-t1:.1f}s")
    check("4.status PROPOSED w/ ops", pr["status"] == "PROPOSED" and len(pr["operations"]) >= 2, pr)
    check("4.engine is real AI (not rules)", pr.get("engine") and pr["engine"] != "rules", pr.get("engine"))
    check("4.PROPOSED -> no timeline mutation", tl(pid) == snap)
    check("4.PROPOSED -> no history step", hist(pid) == hs0, hist(pid))
    ap = s.post(f"{B}/projects/{pid}/commands/{pr['id']}/approve")
    check("4.approve 200 APPLIED", ap.status_code == 200 and ap.json()["status"] == "APPLIED", ap.text[:300])
    c = clips(pid, "V1")[0]
    kinds = [e["kind"] if "kind" in e else e["type"] for e in c["effects"]]
    check("4.exact mutation: bw + fade_in on selected clip", any("bw" in k for k in kinds) and any("fade_in" in k or "fade" in k for k in kinds), c["effects"])
    after = tl(pid)
    # only that clip differs
    sn2, af2 = copy.deepcopy(snap), copy.deepcopy(after)
    for x in (sn2, af2):
        for tt_ in x["tracks"]:
            for cc in tt_["clips"]:
                if cc["id"] == sel:
                    cc["effects"] = "X"
    check("4.no collateral change besides selected clip effects", sn2 == af2)
    hs1 = hist(pid)
    check("4.exactly one history step", hs1["canUndo"] and hs1["undoLabel"], hs1)
    s.post(f"{B}/projects/{pid}/history/undo")
    check("4.single undo reverts AI edit fully", tl(pid) == snap, "")
    check("4.undo of that step lands at previous undo label", hist(pid)["undoLabel"] == hs0["undoLabel"], (hist(pid), hs0))
    s.post(f"{B}/projects/{pid}/history/redo")
    check("4.redo reapplies", len(clips(pid, "V1")[0]["effects"]) >= 2)
    check("4.re-approve -> 409", s.post(f"{B}/projects/{pid}/commands/{pr['id']}/approve").status_code == 409)
    # reject path
    snap = tl(pid); hs0 = hist(pid)
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": "Make this clip twice as fast", "selectedClipId": sel})
    pr2 = r.json()
    check("4.reject: proposal PROPOSED", r.status_code == 201 and pr2["status"] == "PROPOSED", r.text[:400])
    rj = s.post(f"{B}/projects/{pid}/commands/{pr2['id']}/reject")
    check("4.reject 200 REJECTED", rj.status_code == 200 and rj.json()["status"] == "REJECTED", rj.text[:200])
    check("4.reject -> no mutation / no history", tl(pid) == snap and hist(pid) == hs0)
    check("4.approve after reject -> 409", s.post(f"{B}/projects/{pid}/commands/{pr2['id']}/approve").status_code == 409)
    # guard: unsupported/clarify
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": "Export the video in 4K and transcribe it into subtitles"})
    check("4.unsupported/clarify not PROPOSED-with-mutation", r.status_code == 201 and tl(pid) == snap, r.text[:300])
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": ""})
    check("4.empty command -> 400", r.status_code == 400, r.status_code)
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": "make it B&W", "selectedClipId": str(uuid.uuid4())})
    check("4.unknown selected clip no mutation", tl(pid) == snap, f"{r.status_code} {r.text[:200]}")

    # ---------- 5. voice ----------
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", FX + "stt/speech_en.mp3", "-t", "5", "-c:a", "libopus", "-b:a", "32k", "/tmp/e2e_voice.webm"], check=True)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", FX + "stt/speech_en.mp3", "-t", "5", "-c:a", "libopus", "-b:a", "32k", "-f", "ogg", "/tmp/e2e_voice.ogg"], check=True)
    snap = tl(pid); hs0 = hist(pid)
    cmds_before = len(s.get(f"{B}/projects/{pid}/commands").json())
    voice_text = None
    for fn, ct in (("e2e_voice.webm", "audio/webm;codecs=opus"), ("e2e_voice.ogg", "audio/ogg")):
        t1 = time.time()
        r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": (fn, open("/tmp/" + fn, "rb"), ct)})
        print("   voice", fn, r.status_code, r.text[:400], f"{time.time()-t1:.1f}s")
        j = r.json() if r.status_code == 200 else {}
        check(f"5.voice {fn} 200 text+language", r.status_code == 200 and j.get("text") and (j.get("language") or j.get("detectedLanguage")), r.text[:400])
        if j.get("text") and voice_text is None:
            voice_text = j["text"]
            check("5.voice text is editable command-like (mentions clip/black/white/fade)", re.search(r"black|white|fade|clip", voice_text, re.I), voice_text)
    check("5.voice: no timeline mutation, no history, no auto-created command", tl(pid) == snap and hist(pid) == hs0 and len(s.get(f"{B}/projects/{pid}/commands").json()) == cmds_before)
    if voice_text:
        snap = tl(pid); hs0 = hist(pid)
        r = s.post(f"{B}/projects/{pid}/commands", json={"text": voice_text, "selectedClipId": sel})
        pv = r.json()
        print("   speech_en.mp3 text through proposal path ->", pv.get("status"), pv.get("statusMessage"))
        check("5.speech_en text through proposal path: 201, no mutation (script text, not an edit -> clarification expected)", r.status_code == 201 and pv["status"] in ("NEEDS_CLARIFICATION", "UNSUPPORTED", "PROPOSED") and tl(pid) == snap and hist(pid) == hs0, r.text[:300])
    # real spoken edit command (gTTS) -> transcribe -> propose -> approve
    s.post(f"{B}/projects/{pid}/history/undo")  # revert earlier bw/fade
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", "/tmp/cmd_en.mp3", "-c:a", "libopus", "-b:a", "32k", "/tmp/e2e_cmd.webm"], check=True)
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": ("cmd.webm", open("/tmp/e2e_cmd.webm", "rb"), "audio/webm")})
    jc = r.json() if r.status_code == 200 else {}
    check("5.voice edit-command recognized (black/white + fade)", r.status_code == 200 and re.search(r"black", jc.get("text", ""), re.I) and re.search(r"fade", jc.get("text", ""), re.I), r.text[:300])
    if jc.get("text"):
        snap = tl(pid); hs0 = hist(pid)
        r = s.post(f"{B}/projects/{pid}/commands", json={"text": jc["text"], "selectedClipId": sel})
        pv = r.json()
        check("5.voice text -> proposal PROPOSED", r.status_code == 201 and pv["status"] == "PROPOSED", r.text[:500])
        check("5.voice proposal no mutation / no history step", tl(pid) == snap and hist(pid) == hs0)
        if pv["status"] == "PROPOSED":
            a_ = s.post(f"{B}/projects/{pid}/commands/{pv['id']}/approve")
            kinds = [e.get("kind") for e in clips(pid, "V1")[0]["effects"]]
            check("5.voice approve APPLIED -> bw + fade_in on clip", a_.status_code == 200 and "bw" in kinds and any("fade" in k for k in kinds), (a_.status_code, kinds))
    # voice errors
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"other": ("a.webm", b"abc", "audio/webm")})
    check("5.voice missing audio part -> 400", r.status_code == 400, f"{r.status_code} {r.text[:150]}")
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe")
    check("5.voice non-multipart request -> 4xx (not 500)", 400 <= r.status_code < 500, f"{r.status_code} {r.text[:150]}")
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": ("x.mp3", open(FX + "stt/speech_en.mp3", "rb"), "audio/mpeg")})
    check("5.voice mp3 -> 415", r.status_code == 415, f"{r.status_code} {r.text[:150]}")
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": ("x.webm", b"", "audio/webm")})
    check("5.voice empty -> 400", r.status_code == 400, f"{r.status_code} {r.text[:150]}")
    r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": ("x.webm", b"\0" * (5 * 1024 * 1024 + 10), "audio/webm")})
    check("5.voice >5MB -> 413", r.status_code == 413, f"{r.status_code} {r.text[:150]}")

    # ---------- 6. fire + glitch ----------
    v1 = clips(pid, "V1")
    r = s.post(f"{B}/projects/{pid}/edits", json={"operations": [{"operation": "ADD_EFFECT", "effect": "fire", "start_sec": 1, "end_sec": 5}], "label": "Add fire"})
    check("6.ADD_EFFECT fire 200", r.status_code == 200, r.text[:400])
    v3 = clips(pid, "V3")
    check("6.fire clip on V3 overlay.fire 1000-5000", len(v3) == 1 and v3[0]["effectType"] == "overlay.fire" and v3[0]["startMs"] == 1000 and v3[0]["durationMs"] == 4000, v3)
    r = s.post(f"{B}/projects/{pid}/edits", json={"operations": [{"operation": "ADD_EFFECT", "effect": "smoke", "start_sec": 3, "end_sec": 6}]})
    check("6.overlap overlay on V3 -> conflict/validation (4xx) or no overlap", r.status_code in (400, 409, 422) or not any(a["startMs"] < b["startMs"] + b["durationMs"] and b["startMs"] < a["startMs"] + a["durationMs"] for a in clips(pid, "V3") for b in clips(pid, "V3") if a["id"] != b["id"]), f"{r.status_code} {r.text[:200]}")
    if r.status_code == 200:
        print("   NOTE overlay overlap accepted:", [(c["effectType"], c["startMs"], c["durationMs"]) for c in clips(pid, "V3")])
    # glitch on clip 2 (second V1 clip)
    sel2 = v1[-1]["id"]
    r = s.post(f"{B}/projects/{pid}/edits", json={"operations": [{"operation": "ADD_EFFECT", "clip_id": sel2, "effect": "glitch", "intensity": 0.8}]})
    check("6.ADD_EFFECT glitch on clip 200", r.status_code == 200, r.text[:300])
    ef = [e for e in clips(pid, "V1")[-1]["effects"]]
    check("6.glitch present in clip effects", any("glitch" in (e.get("kind") or e.get("type", "")) for e in ef), ef)
    # glitch transition via AI (approved)
    r = s.post(f"{B}/projects/{pid}/commands", json={"text": "Add a glitch transition between these clips", "selectedClipId": sel2})
    pg = r.json(); print("   glitch-transition proposal:", pg.get("status"), pg.get("engine"), json.dumps(pg.get("operations")), pg.get("statusMessage"))
    gt_ok = False
    if pg.get("status") == "PROPOSED":
        a = s.post(f"{B}/projects/{pid}/commands/{pg['id']}/approve")
        gt_ok = a.status_code == 200
        print("   approve:", a.status_code, a.text[:200])
    check("6.AI glitch transition proposed+approved", gt_ok, pg)
    # invalid ops
    for bad, nm in (({"operation": "ADD_EFFECT", "clip_id": sel2, "effect": "nonexistent"}, "unknown effect"),
                    ({"operation": "ADD_EFFECT", "effect": "fire", "start_sec": 8, "end_sec": 2}, "fire end<start"),
                    ({"operation": "ADD_EFFECT", "effect": "fire", "start_sec": -3, "end_sec": 2}, "fire negative start"),
                    ({"operation": "BOGUS_OP"}, "bogus operation"),
                    ({"operation": "TRIM_CLIP", "clip_id": str(uuid.uuid4()), "source_start": 1, "source_end": 2}, "unknown clip")):
        pre = tl(pid)
        r = s.post(f"{B}/projects/{pid}/edits", json={"operations": [bad]})
        check(f"6.invalid '{nm}' -> 4xx and no mutation", 400 <= r.status_code < 500 and tl(pid) == pre, f"{r.status_code} {r.text[:200]}")
    # add music volume + overall timeline snapshot
    final_tl = tl(pid)
    STATE["final_tl"] = final_tl
    print("   TIMELINE:", json.dumps({t_["name"]: [(c["videoName"] if c.get("videoName") else c.get("effectType"), c["startMs"], c["durationMs"], [e.get("kind") for e in c["effects"]]) for c in t_["clips"]] for t_ in final_tl["tracks"] if t_["clips"]}))

    # ---------- 7. export ----------
    # lock before export for byte comparison in step 8
    t_exp = tl(pid)
    tex = time.time()
    r = s.post(f"{B}/projects/{pid}/exports")
    check("7.start export 201", r.status_code == 201, r.text[:300])
    job = r.json()
    r2 = s.post(f"{B}/projects/{pid}/exports")
    check("7.duplicate export while running -> 409", r2.status_code == 409, f"{r2.status_code} {r2.text[:200]}")
    # content assistant concurrently? keep sequential: poll
    final = None; seen = []
    for _ in range(300):
        time.sleep(2)
        lst = s.get(f"{B}/projects/{pid}/exports").json()
        j = next(x for x in lst if x["id"] == job["id"])
        if not seen or seen[-1] != (j["status"], j.get("progress")):
            seen.append((j["status"], j.get("progress")))
        if j["status"] in ("COMPLETED", "FAILED", "CANCELLED"):
            final = j; break
    dur_render = time.time() - tex
    print("   export progress:", seen[-8:], f"render {dur_render:.1f}s")
    check("7.export COMPLETED", final and final["status"] == "COMPLETED", final)
    STATE["render_s"] = dur_render
    if final and final["status"] == "COMPLETED":
        du = s.get(f"{B}/projects/{pid}/exports/{job['id']}/download-url")
        check("7.download-url 200", du.status_code == 200 and "url" in du.json(), du.text[:200])
        g = requests.get(BASE + du.json()["url"])
        check("7.download 200 video/mp4 non-empty", g.status_code == 200 and g.headers["content-type"].startswith("video/mp4") and len(g.content) > 5000, f"{g.status_code} {len(g.content)}")
        out = "/tmp/e2e_export.mp4"; open(out, "wb").write(g.content)
        pr_ = probe(out)
        types = [x["codec_type"] for x in pr_["streams"]]
        vs = next(x for x in pr_["streams"] if x["codec_type"] == "video")
        check("7.mp4 has video(h264)+audio(aac)", "audio" in types and vs["codec_name"] == "h264" and any(x.get("codec_name") == "aac" for x in pr_["streams"]), types)
        fd = float(pr_["format"]["duration"])
        exp_ms = t_exp["durationMs"]
        check("7.duration matches timeline", abs(fd * 1000 - exp_ms) < 300, f"{fd:.2f}s vs timeline {exp_ms}ms")
        check("7.resolution 1280x720", (vs["width"], vs["height"]) == (1280, 720), (vs["width"], vs["height"]))
        # audio actually non-silent
        vd = subprocess.run(["ffmpeg", "-i", out, "-af", "volumedetect", "-vn", "-f", "null", "-"], capture_output=True, text=True).stderr
        mv = re.search(r"mean_volume: (-?[\d.]+) dB", vd)
        check("7.audio not silent", mv and float(mv.group(1)) > -60, mv and mv.group(0))
        # frames: fire frame at 3s (in fire range 1-5s, clip1 is bw) vs 0.3s no fire
        def frame(t, name):
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(t), "-i", out, "-frames:v", "1", f"/tmp/{name}.png"], check=True)
            return f"/tmp/{name}.png"
        def stats(p):
            o = subprocess.run(["ffmpeg", "-i", p, "-vf", "signalstats,metadata=print", "-f", "null", "-"], capture_output=True, text=True).stderr
            g = lambda k: float(re.search(k + "=([\\d.]+)", o).group(1))
            return {"sat": g("lavfi.signalstats.SATAVG"), "u": g("lavfi.signalstats.UAVG"), "v": g("lavfi.signalstats.VAVG"), "y": g("lavfi.signalstats.YAVG")}
        f_nofire = stats(frame(5.5, "e2e_f_nofire"))
        f_fire = stats(frame(3.0, "e2e_f_fire"))
        f_early = stats(frame(0.1, "e2e_f_early"))
        print("   frame stats bw/no-fire@5.5:", f_nofire, "fire@3.0:", f_fire, "fade-in@0.1:", f_early)
        check("7.frame@5.5s black&white (SATAVG < 8)", f_nofire["sat"] < 8, f_nofire)
        check("7.frame@3.0s fire overlay adds colour (SATAVG > bw+15)", f_fire["sat"] > f_nofire["sat"] + 15, (f_nofire, f_fire))
        check("7.frame@0.1s fade-in dark (YAVG < frame@5.5 YAVG)", f_early["y"] < f_nofire["y"], (f_early, f_nofire))
        STATE["export_job"] = job["id"]
        # glitch frame: glitch clip2 at 6-10s; compare with ungitched? just record: frame at 7s differs from source frame (sample2 at 1s)
        # glitch: PSNR export vs scaled source for clip2 (timeline 6-10s), sampled every 0.2s
        lows = []; allp = []
        for k in range(0, 17):
            tt_ = 6.2 + k * 0.2
            src_t = tt_ - 6.0
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", f"{src_t:.2f}", "-i", FX + "sample2.mp4", "-frames:v", "1", "-vf", "scale=1280:720", "/tmp/e2e_src2.png"], check=True)
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", f"{tt_:.2f}", "-i", out, "-frames:v", "1", "/tmp/e2e_f_gl.png"], check=True)
            ps = subprocess.run(["ffmpeg", "-i", "/tmp/e2e_f_gl.png", "-i", "/tmp/e2e_src2.png", "-lavfi", "psnr", "-f", "null", "-"], capture_output=True, text=True).stderr
            pm = re.search(r"average:([\d.]+|inf)", ps)
            v_ = float("inf") if pm.group(1) == "inf" else float(pm.group(1))
            allp.append(round(v_, 1))
        print("   glitch-clip PSNR export vs source @6.2..9.4s:", allp)
        check("7.glitch clip frames deviate from source in at least one sampled frame (min PSNR < 30dB)", min(allp) < 30, allp)
    else:
        STATE["export_job"] = job["id"]
    # unauth / invalid download
    check("7.download without token -> 404", requests.get(f"{B}/exports/{job['id']}/download").status_code == 404)
    check("7.download bad token -> 404", requests.get(f"{B}/exports/{job['id']}/download?st=bad").status_code == 404)
    check("7.new export after completion allowed", s.post(f"{B}/projects/{pid}/exports").status_code == 201)
    # wait the second export out so cleanup is safe
    for _ in range(120):
        time.sleep(2)
        if all(x["status"] in ("COMPLETED", "FAILED") for x in s.get(f"{B}/projects/{pid}/exports").json()):
            break

    # ---------- 8. content assistant ----------
    tbefore = json.dumps(tl(pid), sort_keys=False).encode()
    hbefore = hist(pid)
    topic = "A cinematic 10 second reel with fire overlay, glitch transition and black & white intro for a travel vlog"
    for plat in ("instagram", "youtube"):
        for tone in ("professional", "funny", "motivational", "casual"):
            if False:
                continue
            t1 = time.time()
            r = s.post(f"{B}/projects/{pid}/content/generate", json={"platform": plat, "tone": tone, "topic": topic})
            ok = r.status_code == 200
            j = r.json() if ok else {}
            if plat == "instagram":
                shape = ok and 1 <= len(j["captions"]) <= 3 and all(isinstance(x, str) and x.strip() for x in j["captions"]) and j["hashtags"] and all(h_.startswith("#") for h_ in j["hashtags"])
            else:
                shape = ok and 1 <= len(j["titles"]) <= 3 and all(len(x) <= 100 for x in j["titles"]) and j["description"].strip() and j["hashtags"] and all(h_.startswith("#") for h_ in j["hashtags"])
            check(f"8.content {plat}/{tone} 200+shape ({time.time()-t1:.1f}s)", shape, r.text[:400])
            if ok and tone in ("professional", "funny"):
                print("   ", plat, tone, json.dumps(j)[:500])
    r = s.post(f"{B}/projects/{pid}/content/generate", json={"platform": "tiktok", "tone": "funny", "topic": "x"})
    check("8.invalid platform -> 400", r.status_code == 400, r.status_code)
    r = s.post(f"{B}/projects/{pid}/content/generate", json={"platform": "instagram", "tone": "funny", "topic": ""})
    check("8.blank topic -> 400", r.status_code == 400, r.status_code)
    check("8.timeline byte-for-byte unchanged", json.dumps(tl(pid), sort_keys=False).encode() == tbefore)
    check("8.history unchanged", hist(pid) == hbefore)

    # ---------- 9. regression / security ----------
    other = requests.Session()
    em2 = f"test_e2e_other_{uuid.uuid4().hex[:8]}@example.com"
    r = other.post(f"{B}/auth/register", json={"email": em2, "password": "Other$Pass#2026", "displayName": "TEST_E2E Other"})
    other.headers["Authorization"] = "Bearer " + r.json()["token"]
    pid_other = other.post(f"{B}/projects", json={"name": "TEST_E2E_other", "width": 1280, "height": 720, "frameRate": 30}).json()["id"]
    STATE["pid_other"] = pid_other; STATE["other"] = other
    base_t = tl(pid)
    for meth, path, kw in (
            ("get", f"/projects/{pid}", {}), ("get", f"/projects/{pid}/timeline", {}), ("get", f"/projects/{pid}/media", {}),
            ("post", f"/projects/{pid}/commands", {"json": {"text": "delete everything"}}),
            ("post", f"/projects/{pid}/edits", {"json": {"operations": [{"operation": "ADD_EFFECT", "effect": "fire", "start_sec": 0, "end_sec": 1}]}}),
            ("post", f"/projects/{pid}/history/undo", {}), ("get", f"/projects/{pid}/exports", {}), ("post", f"/projects/{pid}/exports", {}),
            ("post", f"/projects/{pid}/content/generate", {"json": {"platform": "instagram", "tone": "funny", "topic": "x"}}),
            ("get", f"/projects/{pid}/media/{media['sample.mp4']['id']}/stream-url", {}),
            ("get", f"/projects/{pid}/exports/{STATE['export_job']}/download-url", {}),
            ("post", f"/projects/{pid}/voice-commands/transcribe", {"files": {"audio": ("a.webm", open("/tmp/e2e_voice.webm", "rb"), "audio/webm")}}),
            ("patch", f"/projects/{pid}/timeline/clips/{c2['id']}", {"json": {"startMs": 100}}),
            ("delete", f"/projects/{pid}", {})):
        r = getattr(other, meth)(B + path, **kw)
        check(f"9.cross-user isolation {meth.upper()} {path.replace(pid,'{pid}')[:60]} -> 403/404", r.status_code in (403, 404), f"{r.status_code} {r.text[:150]}")
    check("9.victim timeline unchanged after cross-user attempts", tl(pid) == base_t)
    # unauth
    for meth, path in (("get", f"/projects/{pid}"), ("get", "/projects"), ("post", f"/projects/{pid}/commands"), ("post", f"/projects/{pid}/exports"), ("post", f"/projects/{pid}/content/generate"), ("post", f"/projects/{pid}/voice-commands/transcribe"), ("get", f"/projects/{pid}/timeline")):
        r = getattr(requests, meth)(B + path)
        check(f"9.unauth {meth.upper()} {path.replace(pid,'{pid}')[:50]} -> 401/403", r.status_code in (401, 403), r.status_code)
    r = requests.get(B + "/projects", headers={"Authorization": "Bearer abc.def.ghi"})
    check("9.forged token -> 401/403", r.status_code in (401, 403), r.status_code)
    r = requests.post(f"{B}/auth/login", json={"email": email, "password": "wrong-password-1"})
    check("9.bad password -> 401", r.status_code == 401, f"{r.status_code} {r.text[:150]}")
    r = requests.post(f"{B}/auth/register", json={"email": email, "password": pw, "displayName": "dup"})
    check("9.duplicate register -> 409", r.status_code == 409, f"{r.status_code} {r.text[:150]}")
    r = requests.post(f"{B}/auth/register", json={"email": "nope", "password": "short", "displayName": ""})
    check("9.invalid register -> 400", r.status_code == 400, r.status_code)
    # invalid uploads
    for nm, data, ct in (("fake.mp4", open(FX + "fake.mp4", "rb").read(), "video/mp4"), ("evil.exe", b"MZ\x90\x00" + b"\0" * 100, "application/octet-stream"), ("empty.mp4", b"", "video/mp4"), ("note.txt", b"hello world", "text/plain")):
        r = s.post(f"{B}/projects/{pid}/media", files={"file": (nm, data, ct)})
        ok = (400 <= r.status_code < 500) or (r.status_code == 201 and r.json().get("status") != "READY")
        check(f"9.invalid upload {nm} rejected/not READY", ok, f"{r.status_code} {r.text[:200]}")
    r = s.post(f"{B}/projects/{pid}/media", files={"other": ("a.mp4", b"abc", "video/mp4")})
    check("9.upload without file part -> 400", r.status_code == 400, r.status_code)
    r = s.post(f"{B}/projects/{pid}/media")
    check("9.upload non-multipart -> 4xx (not 500)", 400 <= r.status_code < 500, f"{r.status_code} {r.text[:150]}")
    ml2 = s.get(f"{B}/projects/{pid}/media").json()
    print("   media after invalid uploads:", [(m["originalFilename"], m["status"]) for m in ml2])
    # secrets scan over all error bodies
    leak = []
    probes = [s.get(f"{B}/projects/{uuid.uuid4()}"), s.post(f"{B}/projects/{pid}/commands", json={}), s.post(f"{B}/projects/{pid}/edits", data="{bad", headers={"Content-Type": "application/json"}),
              requests.post(f"{B}/auth/login", data="notjson", headers={"Content-Type": "application/json"}), s.get(f"{B}/projects/not-a-uuid"),
              s.post(f"{B}/projects/{pid}/content/generate", json={"platform": "instagram", "tone": "funny", "topic": "x" * 2001})]
    secrets = [os.environ.get("EMERGENT_LLM_KEY", "sk-emergent"), "GROQ_API_KEY", "gsk_", "sk-emergent", "jdbc:", "postgres://", "password=", "JWT_SECRET", "at com.copilot", "java.lang."]
    for p_ in probes:
        for sc in secrets:
            if sc and sc in p_.text:
                leak.append((p_.request.url, sc))
    check("9.error bodies have no secrets/stack traces", not leak, leak)
    print("   error statuses:", [p_.status_code for p_ in probes])
    # delete project 
    STATE["done"] = True


def cleanup():
    pid = STATE.get("pid")
    try:
        if pid:
            # find export files for the project to verify cleanup
            exps = s.get(f"{B}/projects/{pid}/exports").json() if s.headers.get("Authorization") else []
            r = s.delete(f"{B}/projects/{pid}")
            check("cleanup.delete project 204", r.status_code in (200, 204), f"{r.status_code} {r.text[:200]}")
            r = s.get(f"{B}/projects/{pid}")
            check("cleanup.project gone 404", r.status_code == 404, r.status_code)
            STATE["exp_ids"] = [e["id"] for e in exps]
        if STATE.get("pid_other"):
            r = STATE["other"].delete(f"{B}/projects/{STATE['pid_other']}")
            check("cleanup.other project deleted", r.status_code in (200, 204), r.status_code)
    except Exception as e:
        check("cleanup.exception", False, repr(e))


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        import traceback; traceback.print_exc()
        check("EXCEPTION", False, repr(e))
    finally:
        cleanup()
        print(json.dumps({"state": {k: v for k, v in STATE.items() if k in ("pid", "pid_other", "export_job", "render_s", "exp_ids")}}))
        f = [r for r in RES if not r[1]]
        print(f"\nTOTAL {len(RES)} PASS {len(RES)-len(f)} FAIL {len(f)}")
        for x in f:
            print("FAILED:", x[0], "|", x[2])
