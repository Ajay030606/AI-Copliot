"""Export (FFmpeg render) end-to-end test against the real API.

Run: python3 tests/export_render_test.py
1) A/V sync: a test clip with a white flash + 1 kHz beep at every whole second is trimmed, split, reordered and
   sped up 2x; flash onsets (video) and beep onsets (audio) in the exported MP4 must line up within one frame
   and land at the expected timeline times.
2) Feature render: fire + smoke overlays, glitch (clip + V3 range), B&W, fade, background music with volume and fade.
"""
import re
import subprocess
import sys
import time

import requests

B = "http://localhost:8001/api"
FF = "/root/tools/ffmpeg/ffmpeg"
FX = "/app/tests/fixtures/"
s = requests.Session()
s.headers["Authorization"] = "Bearer " + s.post(f"{B}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo!2345"}).json()["token"]


CREATED = []


def project(name, files):
    pid = s.post(f"{B}/projects", json={"name": name, "width": 1280, "height": 720, "frameRate": 30}).json()["id"]
    CREATED.append(pid)
    ids = {}
    for f, ct in files:
        ids[f] = s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)}).json()["id"]
    tracks = {t["name"]: t["id"] for t in s.get(f"{B}/projects/{pid}/timeline").json()["tracks"]}
    return pid, ids, tracks


def add(pid, track, vid):
    return s.post(f"{B}/projects/{pid}/timeline/clips", json={"trackId": track, "videoId": vid}).json()["id"]


def edits(pid, ops):
    r = s.post(f"{B}/projects/{pid}/edits", json={"operations": ops})
    assert r.status_code == 200, r.text
    return r.json()


def export(pid, out):
    job = s.post(f"{B}/projects/{pid}/exports").json()
    assert "id" in job, job
    for _ in range(240):
        time.sleep(1)
        j = next(x for x in s.get(f"{B}/projects/{pid}/exports").json() if x["id"] == job["id"])
        if j["status"] in ("COMPLETED", "FAILED"):
            break
    assert j["status"] == "COMPLETED", j.get("error")
    url = s.get(f"{B}/projects/{pid}/exports/{job['id']}/download-url").json()["url"]
    with open(out, "wb") as f:
        f.write(requests.get(B.replace("/api", "") + url).content)
    return out


def probe(path):
    o = subprocess.run(["/root/tools/ffmpeg/ffprobe", "-v", "error", "-show_entries", "stream=codec_type,codec_name,duration,width,height",
                        "-of", "csv=p=0", path], capture_output=True, text=True).stdout
    return o.strip().splitlines()


def onsets(times):
    out, last = [], -9
    for t in times:
        if t - last > 0.2:
            out.append(round(t, 3))
        last = t
    return out


def flash_times(path):
    o = subprocess.run([FF, "-i", path, "-vf", "signalstats,metadata=print:key=lavfi.signalstats.YAVG", "-an", "-f", "null", "-"],
                       capture_output=True, text=True).stderr
    times, t = [], None
    for line in o.splitlines():
        m = re.search(r"pts_time:([\d.]+)", line)
        if m:
            t = float(m.group(1))
        m = re.search(r"YAVG=([\d.]+)", line)
        if m and t is not None and float(m.group(1)) > 128:
            times.append(t)
    return onsets(times)


def beep_times(path):
    o = subprocess.run([FF, "-i", path, "-af", "silencedetect=n=-25dB:d=0.02", "-vn", "-f", "null", "-"], capture_output=True, text=True).stderr
    return onsets([float(x) for x in re.findall(r"silence_end: ([\d.]+)", o)])


ok = True
try:
    # ---- 1) A/V sync with trim, split, ordering, speed
    pid, ids, tr = project("Export sync test", [("sync.mp4", "video/mp4")])
    a = add(pid, tr["V1"], ids["sync.mp4"])
    b = add(pid, tr["V1"], ids["sync.mp4"])
    edits(pid, [{"operation": "TRIM_CLIP", "clip_id": b, "source_start": 1.75, "source_end": 5.75},
                {"operation": "TRIM_CLIP", "clip_id": a, "source_start": 0.5, "source_end": 4.5},
                {"operation": "MOVE_CLIP", "clip_id": b, "start_sec": 0},
                {"operation": "MOVE_CLIP", "clip_id": a, "start_sec": 4},  # reordered: b (source 2-6) first, then a
                {"operation": "SET_SPEED", "clip_id": b, "speed": 2}])  # b -> 2 s long, a shifted to 2 s by ripple
    edits(pid, [{"operation": "SPLIT_CLIP", "clip_id": a, "at_sec": 3.25}])
    tl = s.get(f"{B}/projects/{pid}/timeline").json()
    print("timeline:", [(c["startMs"], c["durationMs"], c["sourceInMs"], c["speed"]) for t in tl["tracks"] for c in t["clips"]])
    out = export(pid, "/tmp/export_sync.mp4")
    print("streams:", probe(out))
    fl, bp = flash_times(out), [b2 for b2 in beep_times(out) if b2 < 6.0 - 0.05]  # silencedetect also reports EOF
    # b: source 1.75-5.75 at 2x from t=0 -> flashes at 0.125, 0.625, 1.125, 1.625 ; a: source 0.5-4.5 from t=2 -> 2.5, 3.5, 4.5, 5.5
    expected = [0.125, 0.625, 1.125, 1.625, 2.5, 3.5, 4.5, 5.5]
    print("expected:", expected)
    print("flashes :", fl)
    print("beeps   :", bp)
    for name, got in (("video", fl), ("audio", bp)):
        if len(got) != len(expected) or any(abs(g - e) > 0.04 for g, e in zip(got, expected)):  # within one frame @30fps
            print(f"FAIL {name} timing mismatch"); ok = False
    if len(fl) == len(bp):
        drift = max(abs(f - b2) for f, b2 in zip(fl, bp))
        print(f"max A/V offset: {drift*1000:.0f} ms")
        if drift > 0.045:
            ok = False

    # ---- 2) effects render
    pid, ids, tr = project("Export effects test", [("sample.mp4", "video/mp4"), ("sample2.mp4", "video/mp4"), ("music.mp3", "audio/mpeg")])
    c1 = add(pid, tr["V1"], ids["sample.mp4"])
    c2 = add(pid, tr["V1"], ids["sample2.mp4"])
    edits(pid, [{"operation": "ADD_EFFECT", "effect": "fire", "start_sec": 1, "end_sec": 3, "opacity": 0.7},
                {"operation": "ADD_EFFECT", "effect": "smoke", "start_sec": 7, "end_sec": 9, "opacity": 0.5, "position": "top-right"},
                {"operation": "ADD_EFFECT", "effect": "glitch", "clip_id": c2, "intensity": 0.6},
                {"operation": "ADD_EFFECT", "effect": "glitch", "start_sec": 4, "end_sec": 5.5},
                {"operation": "ADD_EFFECT", "effect": "bw", "clip_id": c1},
                {"operation": "ADD_TRANSITION", "transition": "fade_in", "clip_id": c1, "duration_sec": 0.5},
                {"operation": "ADD_TRANSITION", "transition": "cross_dissolve", "clip_id": c2, "duration_sec": 0.5},
                {"operation": "ADD_AUDIO", "media_id": ids["music.mp3"], "track": "A2", "volume": 0.3},
                {"operation": "AUDIO_FADE", "track": "A2", "direction": "out", "duration_sec": 2}])
    out = export(pid, "/tmp/export_fx.mp4")
    st = probe(out)
    print("fx streams:", st)
    dur = float(st[0].split(",")[-1]) if st else 0
    if not st or abs(dur - 12.04) > 0.15:
        print("FAIL fx duration", dur); ok = False
    for t, path in ((0.1, "/tmp/fx_fade.png"), (2.0, "/tmp/fx_fire.png"), (4.6, "/tmp/fx_glitch.png"), (8.0, "/tmp/fx_smoke.png")):
        subprocess.run([FF, "-y", "-loglevel", "error", "-ss", str(t), "-i", out, "-frames:v", "1", path])
    print("frames: /tmp/fx_fade.png /tmp/fx_fire.png /tmp/fx_glitch.png /tmp/fx_smoke.png")

finally:
    for p in CREATED:  # keep the demo account clean (frames above were already extracted)
        s.delete(f"{B}/projects/{p}")

print("RESULT", "PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
