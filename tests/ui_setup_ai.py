# Creates TEST_ user + project with sample.mp4 on V1 (0s) and sample2.mp4 (6s), music uploaded; prints JSON for UI tests
import json, uuid, requests, sys
sys.path.insert(0, "/app/backend/tests")
from conftest import BASE, FIX

s = requests.Session()
email = f"test_ui_ai_{uuid.uuid4().hex[:8]}@example.com"
tok = s.post(f"{BASE}/auth/register", json={"email": email, "password": "Passw0rd!x", "displayName": "TEST UI AI"}).json()["token"]
s.headers["Authorization"] = f"Bearer {tok}"
pid = s.post(f"{BASE}/projects", json={"name": "TEST_UI_AI", "width": 1920, "height": 1080, "frameRate": 30}).json()["id"]
def up(n, mime):
    with open(f"{FIX}/{n}", "rb") as f:
        return s.post(f"{BASE}/projects/{pid}/media", files={"file": (n, f, mime)}).json()
m1, m2 = up("sample.mp4", "video/mp4"), up("sample2.mp4", "video/mp4")
up("music.mp3", "audio/mpeg")
tl = s.get(f"{BASE}/projects/{pid}/timeline").json()
v1 = next(t for t in tl["tracks"] if t["name"] == "V1")["id"]
c1 = s.post(f"{BASE}/projects/{pid}/timeline/clips", json={"trackId": v1, "videoId": m1["id"]}).json()
c2 = s.post(f"{BASE}/projects/{pid}/timeline/clips", json={"trackId": v1, "videoId": m2["id"], "startMs": 6000}).json()
print(json.dumps({"email": email, "password": "Passw0rd!x", "token": tok, "pid": pid, "c1": c1["id"], "c2": c2["id"]}))
