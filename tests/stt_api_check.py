# Uploads speech_{en,hi,mr}.mp4 into a project, transcribes (auto-detect + forced), checks timestamps and editing.
import json, sys, time, requests
BASE = "https://7dfaf927-e5af-4fe7-bed4-2796e45e17e1.preview.emergentagent.com/api"; FIX = "/app/tests/fixtures/stt"
s = requests.Session()
s.headers["Authorization"] = "Bearer " + s.post(f"{BASE}/auth/login", json={"email": "perf_fx@example.com", "password": "Passw0rd!x"}).json()["token"]
pid = s.post(f"{BASE}/projects", json={"name": "STT_test", "width": 1920, "height": 1080, "frameRate": 30}).json()["id"]
def wait(mid):
    for _ in range(90):
        r = s.get(f"{BASE}/projects/{pid}/media/{mid}/transcript").json()
        if r["status"] != "PROCESSING": return r
        time.sleep(2)
for lang in ["en", "hi", "mr"]:
    with open(f"{FIX}/speech_{lang}.mp4", "rb") as f:
        m = s.post(f"{BASE}/projects/{pid}/media", files={"file": (f"speech_{lang}.mp4", f, "video/mp4")}).json()
    for req in ["auto", lang]:
        t0 = time.time(); st = s.post(f"{BASE}/projects/{pid}/media/{m['id']}/transcript", json={"language": req})
        r = wait(m["id"])
        print(f"[{lang}] req={req} http={st.status_code} status={r['status']} detected={r['detectedLanguage']} ({r['detectedLanguageName']}) {time.time()-t0:.1f}s err={r['error']}")
        for g in r["segments"]: print(f"    {g['start']:6.2f}-{g['end']:6.2f} {g['text']}")
    if lang == "hi":
        g = r["segments"][0]
        e = s.patch(f"{BASE}/projects/{pid}/media/{m['id']}/transcript/segments/{g['id']}", json={"text": "संपादित पाठ"}).json()
        g2 = e["segments"][0]
        print("  edit:", g2["text"], g2["edited"], "timestamps preserved:", (g2["start"], g2["end"]) == (g["start"], g["end"]))
print("project", pid)
# error cases
print("bad lang:", s.post(f"{BASE}/projects/{pid}/media/{m['id']}/transcript", json={"language": "fr"}).text[:160])
