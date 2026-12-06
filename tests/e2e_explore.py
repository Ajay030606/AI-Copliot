import json, uuid, requests, sys
B = open("/app/frontend/.env").read().split("REACT_APP_BACKEND_URL=")[1].split()[0].rstrip("/") + "/api"
FX = "/app/tests/fixtures/"
s = requests.Session()
email = f"test_e2e_{uuid.uuid4().hex[:8]}@example.com"
r = s.post(f"{B}/auth/register", json={"email": email, "password": "Reel$Maker#2026", "displayName": "TEST_E2E Editor"})
print(r.status_code, r.text[:300])
s.headers["Authorization"] = "Bearer " + r.json()["token"]
r = s.post(f"{B}/projects", json={"name": "TEST_E2E_project", "width": 1280, "height": 720, "frameRate": 30})
print(r.status_code, r.text[:500]); pid = r.json()["id"]
out = {}
for f, ct in (("sample.mp4", "video/mp4"), ("sample2.mp4", "video/mp4"), ("music.mp3", "audio/mpeg")):
    r = s.post(f"{B}/projects/{pid}/media", files={"file": (f, open(FX + f, "rb"), ct)})
    print(f, r.status_code, r.text[:600]); out[f] = r.json()
tl = s.get(f"{B}/projects/{pid}/timeline"); print(tl.text[:1500])
m = out["sample.mp4"]["id"]
print(s.get(f"{B}/projects/{pid}/media/{m}/stream-url").text)
print(s.get(f"{B}/projects/{pid}/history").text)
print(s.get(f"{B}/effects/catalog").text[:1500])
print(json.dumps({"pid": pid, "email": email}))
open("/tmp/e2e_explore.json", "w").write(json.dumps({"pid": pid, "token": s.headers["Authorization"]}))
