# Creates a TEST_ user + project with two V1 clips for UI testing; prints token/pid/clip ids as JSON
import json, uuid, requests
from api.test_milestone2 import API, H, _project, _media, _tracks

email = f"test_ui2_{uuid.uuid4().hex[:8]}@example.com"
tok = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST UI"}).json()["token"]
pid = _project(tok, "TEST_UI_M2")
m = _media(tok, pid)
t = _tracks(tok, pid)
c1 = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": m["id"]}, headers=H(tok)).json()
c2 = requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": m["id"], "startMs": 8000}, headers=H(tok)).json()
print(json.dumps({"email": email, "token": tok, "pid": pid, "c1": c1["id"], "c2": c2["id"]}))
