# Edge probes: cross-project media, cross-user track patch, media delete on locked track
import uuid, requests
BASE = [l.split("=", 1)[1].strip() for l in open("/app/frontend/.env") if l.startswith("REACT_APP_BACKEND_URL")][0] + "/api"
def reg():
    r = requests.post(f"{BASE}/auth/register", json={"email": f"test_edge_{uuid.uuid4().hex[:6]}@example.com", "password": "Passw0rd-123", "displayName": "TEST"})
    return {"Authorization": "Bearer " + r.json()["token"]}
A, B = reg(), reg()
p1 = requests.post(f"{BASE}/projects", json={"name": "TEST_e1"}, headers=A).json()["id"]
p2 = requests.post(f"{BASE}/projects", json={"name": "TEST_e2"}, headers=A).json()["id"]
m = requests.post(f"{BASE}/projects/{p2}/media", headers=A, files={"file": ("s.mp4", open("/app/tests/fixtures/sample.mp4", "rb"), "video/mp4")}, data={"durationMs": "6000"}).json()
tl = {t["name"]: t for t in requests.get(f"{BASE}/projects/{p1}/timeline", headers=A).json()["tracks"]}
print("cross-project video clip:", requests.post(f"{BASE}/projects/{p1}/timeline/clips", json={"trackId": tl["V1"]["id"], "videoId": m["id"]}, headers=A).status_code)
print("user B patch A track:", requests.patch(f"{BASE}/projects/{p1}/timeline/tracks/{tl['V1']['id']}", json={"locked": True}, headers=B).status_code)
print("user B delete A media:", requests.delete(f"{BASE}/projects/{p2}/media/{m['id']}", headers=B).status_code)
tl2 = {t["name"]: t for t in requests.get(f"{BASE}/projects/{p2}/timeline", headers=A).json()["tracks"]}
requests.post(f"{BASE}/projects/{p2}/timeline/clips", json={"trackId": tl2["V1"]["id"], "videoId": m["id"]}, headers=A)
requests.patch(f"{BASE}/projects/{p2}/timeline/tracks/{tl2['V1']['id']}", json={"locked": True}, headers=A)
print("delete media whose clip is on LOCKED track:", requests.delete(f"{BASE}/projects/{p2}/media/{m['id']}", headers=A).status_code)
print("locked V1 clips after:", len({t["name"]: t for t in requests.get(f"{BASE}/projects/{p2}/timeline", headers=A).json()["tracks"]}["V1"]["clips"]))
print("upload no content-type:", requests.post(f"{BASE}/projects/{p1}/media", headers=A, files={"file": ("x.bin", b"abc")}).status_code)
print("PUT name only keeps width:", requests.put(f"{BASE}/projects/{p1}", json={"name": "TEST_e1b"}, headers=A).json().get("width"))
print("malformed json:", requests.post(f"{BASE}/projects", data="{bad", headers={**A, "Content-Type": "application/json"}).status_code)
for p in (p1, p2):
    print("cleanup", requests.delete(f"{BASE}/projects/{p}", headers=A).status_code)
