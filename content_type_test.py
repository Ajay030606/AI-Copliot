#!/usr/bin/env python3
"""Final focused REAL HTTP check: unsupported content type -> 415 (never 500)."""
import subprocess, uuid, os
import requests

BASE = open("/app/frontend/.env").read().split("REACT_APP_BACKEND_URL=")[1].split()[0].rstrip("/")
B = BASE + "/api"
FX = "/app/tests/fixtures/"
RES = []


def check(name, ok, detail=""):
    RES.append(ok)
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else "  -> " + str(detail)[:400]), flush=True)


def main():
    r = requests.get(f"{B}/health"); check("GET health 200", r.status_code == 200, r.status_code)
    r = requests.post(f"{B}/health"); check("POST health 405", r.status_code == 405, f"{r.status_code} {r.text[:200]}")

    email = f"test_ct_{uuid.uuid4().hex[:8]}@example.com"
    r = requests.post(f"{B}/auth/register", json={"email": email, "password": "Reel$Maker#2026", "displayName": "TEST_CT user"})
    assert r.status_code == 201, r.text
    s = requests.Session(); s.headers["Authorization"] = "Bearer " + r.json()["token"]
    r = s.post(f"{B}/projects", json={"name": "TEST_CT_project", "width": 1280, "height": 720, "frameRate": 30})
    assert r.status_code == 201, r.text
    pid = r.json()["id"]
    media_id = None
    try:
        for ep in (f"/projects/{pid}/media", f"/projects/{pid}/voice-commands/transcribe"):
            for label, kw in (("no body/no CT", {}),
                              ("application/json", {"data": b'{"a":1}', "headers": {"Content-Type": "application/json"}}),
                              ("application/json empty obj", {"data": b'{}', "headers": {"Content-Type": "application/json"}}),
                              ("text/plain", {"data": b"hello", "headers": {"Content-Type": "text/plain"}})):
                r = s.post(B + ep, **kw)
                body = r.text
                safe = "Unsupported content type" in body and "Exception" not in body and "at com." not in body and "org.springframework" not in body
                check(f"{ep.split('/')[-1]} {label} -> 415 safe", r.status_code == 415 and safe, f"{r.status_code} {body[:200]}")
                if r.status_code == 415: print("    body:", body[:200])
            # unauthenticated sanity
        # multipart missing part -> 400
        r = s.post(f"{B}/projects/{pid}/media", files={"notfile": ("x.txt", b"abc", "text/plain")})
        check("media multipart missing 'file' -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
        r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"other": ("x.webm", b"abc", "audio/webm")})
        check("transcribe multipart missing 'audio' -> 400", r.status_code == 400, f"{r.status_code} {r.text[:200]}")
        # valid multipart upload
        r = s.post(f"{B}/projects/{pid}/media", files={"file": ("sample.mp4", open(FX + "sample.mp4", "rb"), "video/mp4")})
        check("valid multipart upload 201", r.status_code == 201, f"{r.status_code} {r.text[:200]}")
        if r.status_code == 201: media_id = r.json()["id"]
        # valid voice
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", FX + "stt/speech_en.mp3", "-t", "5", "-c:a", "libopus", "-b:a", "32k", "/tmp/ct_voice.webm"], check=True)
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", FX + "stt/speech_en.mp3", "-t", "5", "-c:a", "libopus", "-b:a", "32k", "-f", "ogg", "/tmp/ct_voice.ogg"], check=True)
        for fn, ct in (("ct_voice.webm", "audio/webm;codecs=opus"), ("ct_voice.ogg", "audio/ogg")):
            r = s.post(f"{B}/projects/{pid}/voice-commands/transcribe", files={"audio": (fn, open("/tmp/" + fn, "rb"), ct)})
            j = r.json() if r.status_code == 200 else {}
            check(f"valid voice {fn} 200 with text", r.status_code == 200 and bool(j.get("text")), f"{r.status_code} {r.text[:300]}")
            print("    ", r.text[:200])
        # unauth
        r = requests.post(f"{B}/projects/{pid}/media")
        print("    unauth media no body ->", r.status_code, r.text[:120])
    finally:
        d = s.delete(f"{B}/projects/{pid}")
        print("cleanup project delete ->", d.status_code)
        check("cleanup 204", d.status_code == 204, d.status_code)
        for f in ("/tmp/ct_voice.webm", "/tmp/ct_voice.ogg"):
            if os.path.exists(f): os.remove(f)
    print(f"\n{sum(RES)}/{len(RES)} passed")


main()
