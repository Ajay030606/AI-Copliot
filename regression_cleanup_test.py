#!/usr/bin/env python3
"""Focused REAL HTTP regression: multipart 400s, 405 health, project file cleanup, active export safety."""
import json, os, re, time, uuid, subprocess
import requests

BASE = open("/app/frontend/.env").read().split("REACT_APP_BACKEND_URL=")[1].split()[0].rstrip("/")
B = BASE + "/api"
FX = "/app/tests/fixtures/"
MEDIA = "/app/backend/data/media"
EXPORTS = "/app/backend/data/exports"
RES = []


def check(name, ok, detail=""):
    RES.append((name, bool(ok), str(detail)[:600]))
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else "  -> " + str(detail)[:600]), flush=True)
    return ok


def snap():
    return set(os.listdir(MEDIA)), set(os.listdir(EXPORTS))


def mkuser(tag):
    email = f"test_reg_{tag}_{uuid.uuid4().hex[:8]}@example.com"
    pw = "Reel$Maker#2026"
    r = requests.post(f"{B}/auth/register", json={"email": email, "password": pw, "displayName": "TEST_REG " + tag})
    assert r.status_code == 201, r.text
    s = requests.Session()
    s.headers["Authorization"] = "Bearer " + r.json()["token"]
    return s


def tl(s, pid):
    return s.get(f"{B}/projects/{pid}/timeline").json()


def trk(t, n):
    return next(x for x in t["tracks"] if x["name"] == n)


def upload(s, pid, f, ct="video/mp4"):
    r = s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)})
    assert r.status_code == 201, r.text
    return r.json()


def wait_export(s, pid, jid, timeout=240):
    for _ in range(timeout // 1):
        j = next(x for x in s.get(f"{B}/projects/{pid}/exports").json() if x["id"] == jid)
        if j["status"] in ("COMPLETED", "FAILED", "CANCELLED"):
            return j
        time.sleep(1)
    return j


created = []  # (session, pid)


def main():
    # ---- 3. health ----
    r = requests.get(f"{B}/health"); check("3.GET health 200", r.status_code == 200, r.status_code)
    r = requests.post(f"{B}/health", headers={"Authorization": "Bearer abc.def.ghi"})
    check("3.POST health bad bearer -> 405", r.status_code == 405, f"{r.status_code} {r.text[:200]}")
    r = requests.post(f"{B}/health")
    check("3b.POST health no auth -> 405", r.status_code == 405, f"{r.status_code} {r.text[:200]}")
    r = requests.get(f"{B}/health", headers={"Authorization": "Bearer abc.def.ghi"})
    check("3c.GET health bad bearer still 200", r.status_code == 200, r.status_code)

    A = mkuser("a"); Bs = mkuser("foreign")
    r = A.post(f"{B}/projects", json={"name": "TEST_REG_cleanup", "width": 1280, "height": 720, "frameRate": 30})
    assert r.status_code == 201, r.text
    pid = r.json()["id"]; created.append((A, pid))

    # ---- 1/2. non-multipart ----
    r = A.post(f"{B}/projects/{pid}/media")
    check("1.POST media no body -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
    check("1.msg 'Multipart form data is required'", "Multipart form data is required" in r.text and "Exception" not in r.text and "at com." not in r.text, r.text[:200])
    r = A.post(f"{B}/projects/{pid}/media", data=b"hello", headers={"Content-Type": "application/json"})
    print("   media json body ->", r.status_code, r.text[:150])
    r = A.post(f"{B}/projects/{pid}/media", data=b"hello", headers={"Content-Type": "text/plain"})
    print("   media text/plain ->", r.status_code, r.text[:150])
    r = A.post(f"{B}/projects/{pid}/media", files={"notfile": ("x.txt", b"abc", "text/plain")})
    check("1b.POST media multipart w/o 'file' part -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
    r = A.post(f"{B}/projects/{pid}/voice-commands/transcribe")
    check("2.POST transcribe no body -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
    check("2.msg safe", "Exception" not in r.text and "at com." not in r.text, r.text[:200])
    r = A.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"other": ("x.webm", b"abc", "audio/webm")})
    check("2b.transcribe multipart missing audio -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
    r = A.post(f"{B}/projects/{pid}/voice-commands/transcribe", data=b"x", headers={"Content-Type": "application/json"})
    print("   transcribe json body ->", r.status_code, r.text[:150])

    # ---- 4. cleanup of files ----
    m0, e0 = snap()
    media = upload(A, pid, "sample.mp4")
    m1, _ = snap()
    new_media = sorted(m1 - m0)
    src = [f for f in new_media if not f.endswith(".jpg")]
    thumb = [f for f in new_media if f.endswith(".jpg")]
    check("4.upload produced 1 source + 1 thumbnail file", len(src) == 1 and len(thumb) == 1, new_media)
    src_p = os.path.join(MEDIA, src[0]); thumb_p = os.path.join(MEDIA, thumb[0])
    t = tl(A, pid); V1 = trk(t, "V1")["id"]
    r = A.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": V1, "videoId": media["id"], "startMs": 0})
    check("4.add clip 201", r.status_code == 201, r.text[:200])
    r = A.post(f"{B}/projects/{pid}/exports"); check("4.export start 201", r.status_code == 201, r.text[:200])
    job = r.json()
    j = wait_export(A, pid, job["id"])
    check("4.export COMPLETED", j["status"] == "COMPLETED", j)
    _, e1 = snap()
    new_exp = sorted(e1 - e0)
    check("4.one export file created", len(new_exp) == 1, new_exp)
    exp_p = os.path.join(EXPORTS, new_exp[0]) if new_exp else None
    paths = {"source": src_p, "thumbnail": thumb_p, "export": exp_p}
    print("   PATHS before delete:", {k: (v, os.path.exists(v) if v else None, os.path.getsize(v) if v and os.path.exists(v) else None) for k, v in paths.items()})
    check("4.all 3 files exist before delete", all(v and os.path.exists(v) for v in paths.values()))
    du = A.get(f"{B}/projects/{pid}/exports/{job['id']}/download-url")
    dl_url = BASE + du.json()["url"] if du.status_code == 200 else None
    check("4.download works before delete", dl_url and requests.get(dl_url).status_code == 200, du.status_code)
    # foreign users cannot trigger cleanup
    r = Bs.delete(f"{B}/projects/{pid}")
    check("6.foreign DELETE project -> 403/404", r.status_code in (403, 404), f"{r.status_code} {r.text[:150]}")
    r = requests.delete(f"{B}/projects/{pid}")
    check("6.unauth DELETE project -> 401/403", r.status_code in (401, 403), r.status_code)
    r = requests.delete(f"{B}/projects/{pid}", headers={"Authorization": "Bearer forged.token.value"})
    check("6.forged-token DELETE -> 401/403", r.status_code in (401, 403), r.status_code)
    r = Bs.delete(f"{B}/projects/{pid}/media/{media['id']}")
    check("6.foreign DELETE media -> 403/404", r.status_code in (403, 404), r.status_code)
    check("6.files + project intact after foreign attempts", all(os.path.exists(v) for v in paths.values()) and A.get(f"{B}/projects/{pid}").status_code == 200)
    check("6.foreign download-url -> 403/404", Bs.get(f"{B}/projects/{pid}/exports/{job['id']}/download-url").status_code in (403, 404))
    # real delete
    r = A.delete(f"{B}/projects/{pid}")
    check("4.DELETE project 204", r.status_code == 204, f"{r.status_code} {r.text[:200]}")
    created.pop(0)
    after = {k: os.path.exists(v) for k, v in paths.items()}
    print("   PATHS after delete exist:", after)
    check("4.source/thumbnail/export all removed", not any(after.values()), after)
    check("4.project GET -> 404", A.get(f"{B}/projects/{pid}").status_code == 404)
    check("4.project not in list", pid not in [p["id"] for p in A.get(f"{B}/projects").json()])
    check("4.export download gone (404)", dl_url and requests.get(dl_url).status_code in (404, 410), requests.get(dl_url).status_code if dl_url else None)
    check("4.exports list/timeline 404", A.get(f"{B}/projects/{pid}/exports").status_code == 404 and A.get(f"{B}/projects/{pid}/timeline").status_code == 404)

    # ---- 5. active export safety ----
    r = A.post(f"{B}/projects", json={"name": "TEST_REG_active_export", "width": 1280, "height": 720, "frameRate": 30})
    pid2 = r.json()["id"]; created.append((A, pid2))
    m0, e0 = snap()
    mv = upload(A, pid2, "sample.mp4"); mv2 = upload(A, pid2, "sample2.mp4")
    m1, _ = snap()
    t = tl(A, pid2); V1 = trk(t, "V1")["id"]
    for i in range(10):
        A.post(f"{B}/projects/{pid2}/timeline/clips", json={"trackId": V1, "videoId": (mv if i % 2 == 0 else mv2)["id"]})
    cl = trk(tl(A, pid2), "V1")["clips"]
    for c in cl[::2]:
        A.post(f"{B}/projects/{pid2}/edits", json={"operations": [{"operation": "ADD_EFFECT", "clip_id": c["id"], "effect": "glitch", "intensity": 0.8}]})
    A.post(f"{B}/projects/{pid2}/edits", json={"operations": [{"operation": "ADD_EFFECT", "effect": "fire", "start_sec": 1, "end_sec": 40}]})
    print("   long timeline duration ms:", tl(A, pid2)["durationMs"])
    r = A.post(f"{B}/projects/{pid2}/exports"); check("5.long export start 201", r.status_code == 201, r.text[:200])
    job2 = r.json(); t0 = time.time()
    r = A.delete(f"{B}/projects/{pid2}")
    st_active = next(x for x in A.get(f"{B}/projects/{pid2}/exports").json() if x["id"] == job2["id"])["status"] if r.status_code != 204 else "n/a"
    print(f"   immediate DELETE while export -> {r.status_code} {r.text[:200]} (export status after: {st_active}, {time.time()-t0:.2f}s)")
    check("5.DELETE during active export -> 409 (not caught if too fast)", r.status_code == 409, f"{r.status_code} {r.text[:200]}")
    if r.status_code == 409:
        check("5.409 message safe", "Exception" not in r.text and "/app/" not in r.text, r.text[:200])
        m2, e2 = snap()
        newm = sorted(m2 - m0)
        check("5.project still exists", A.get(f"{B}/projects/{pid2}").status_code == 200)
        check("5.media files still exist", all(os.path.exists(os.path.join(MEDIA, f)) for f in newm) and len(newm) >= 4, newm)
        # second attempt a bit later while still running
        time.sleep(1)
        cur = next(x for x in A.get(f"{B}/projects/{pid2}/exports").json() if x["id"] == job2["id"])
        if cur["status"] not in ("COMPLETED", "FAILED", "CANCELLED"):
            r2 = A.delete(f"{B}/projects/{pid2}")
            check("5.2nd DELETE still active -> 409", r2.status_code == 409, f"{r2.status_code} (status {cur['status']})")
        else:
            print("   export finished before 2nd attempt")
    j2 = wait_export(A, pid2, job2["id"], 300)
    print("   export2 terminal:", j2["status"], f"after {time.time()-t0:.1f}s")
    check("5.export2 reached terminal state", j2["status"] in ("COMPLETED", "FAILED", "CANCELLED"), j2)
    m3, e3 = snap()
    newm = sorted(m3 - m0); newe = sorted(e3 - e0)
    paths2 = [os.path.join(MEDIA, f) for f in newm] + [os.path.join(EXPORTS, f) for f in newe]
    print("   files for project2 before final delete:", newm, newe)
    r = A.delete(f"{B}/projects/{pid2}")
    check("5.DELETE after terminal -> 204", r.status_code == 204, f"{r.status_code} {r.text[:200]}")
    if r.status_code == 204:
        created.pop()
    check("5.project2 files removed", not any(os.path.exists(p) for p in paths2), [p for p in paths2 if os.path.exists(p)])
    check("5.project2 gone", A.get(f"{B}/projects/{pid2}").status_code == 404)

    # ---- 7. compact smoke ----
    r = A.post(f"{B}/projects", json={"name": "TEST_REG_smoke", "width": 1280, "height": 720, "frameRate": 30})
    pid3 = r.json()["id"]; created.append((A, pid3))
    m0, e0 = snap()
    a = upload(A, pid3, "sample.mp4"); b = upload(A, pid3, "sample2.mp4"); mu = upload(A, pid3, "music.mp3", "audio/mpeg")
    check("7.upload 3 media READY", all(x["status"] == "READY" for x in (a, b, mu)) and a["durationMs"] == 6000, [a["durationMs"], b["durationMs"], mu["durationMs"]])
    t = tl(A, pid3); V1 = trk(t, "V1")["id"]; A2 = trk(t, "A2")["id"]
    c1 = A.post(f"{B}/projects/{pid3}/timeline/clips", json={"trackId": V1, "videoId": a["id"], "startMs": 0}).json()
    c2 = A.post(f"{B}/projects/{pid3}/timeline/clips", json={"trackId": V1, "videoId": b["id"]}).json()
    cm = A.post(f"{B}/projects/{pid3}/timeline/clips", json={"trackId": A2, "videoId": mu["id"], "startMs": 0})
    check("7.add clips + music", c2.get("startMs") == 6000 and cm.status_code == 201, (c2, cm.status_code))
    r = A.post(f"{B}/projects/{pid3}/timeline/clips/{c1['id']}/split", json={"atMs": 2500})
    check("7.split", r.status_code in (200, 201), r.text[:150])
    before = tl(A, pid3)
    r = A.post(f"{B}/projects/{pid3}/history/undo"); check("7.undo 200", r.status_code == 200, r.status_code)
    r = A.post(f"{B}/projects/{pid3}/history/redo"); check("7.redo 200 + restores", r.status_code == 200 and tl(A, pid3) == before, r.status_code)
    r = A.post(f"{B}/projects/{pid3}/edits", json={"operations": [{"operation": "ADD_EFFECT", "clip_id": c2["id"], "effect": "bw"}]})
    check("7.manual bw effect", r.status_code == 200, r.text[:150])
    r = A.post(f"{B}/projects/{pid3}/exports"); job3 = r.json()
    check("7.export start 201", r.status_code == 201, r.text[:150])
    j3 = wait_export(A, pid3, job3["id"])
    check("7.export COMPLETED", j3["status"] == "COMPLETED", j3)
    du = A.get(f"{B}/projects/{pid3}/exports/{job3['id']}/download-url")
    g = requests.get(BASE + du.json()["url"]) if du.status_code == 200 else None
    check("7.download mp4", g is not None and g.status_code == 200 and g.headers["content-type"].startswith("video/mp4") and len(g.content) > 5000, g.status_code if g is not None else du.status_code)
    if g is not None:
        open("/tmp/reg_exp.mp4", "wb").write(g.content)
        o = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration:stream=codec_name,codec_type", "-of", "json", "/tmp/reg_exp.mp4"], capture_output=True, text=True).stdout
        pj = json.loads(o)
        check("7.export h264+aac, ~12.04s", abs(float(pj["format"]["duration"]) - 12.042) < 0.4 and {s_["codec_name"] for s_ in pj["streams"]} >= {"h264", "aac"}, pj)
    newm = sorted(snap()[0] - m0); newe = sorted(snap()[1] - e0)
    paths3 = [os.path.join(MEDIA, f) for f in newm] + [os.path.join(EXPORTS, f) for f in newe]
    r = A.delete(f"{B}/projects/{pid3}")
    check("7.cleanup DELETE 204", r.status_code == 204, r.status_code)
    if r.status_code == 204:
        created.pop()
    check("7.smoke files removed", not any(os.path.exists(p) for p in paths3), [p for p in paths3 if os.path.exists(p)])


if __name__ == "__main__":
    try:
        main()
    except Exception:
        import traceback; traceback.print_exc()
        check("EXCEPTION", False, "see trace")
    finally:
        for s, p in created:
            try:
                print("cleanup leftover", p, s.delete(f"{B}/projects/{p}").status_code)
            except Exception as e:
                print("cleanup err", e)
        f = [x for x in RES if not x[1]]
        print(f"\nTOTAL {len(RES)} PASS {len(RES)-len(f)} FAIL {len(f)}")
        for x in f:
            print("FAILED:", x[0], "|", x[2])
