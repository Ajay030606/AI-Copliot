# Edge probes for milestone 2: opacity change on locked V2, concurrent export POST race, cross-user history access
import uuid, requests, concurrent.futures as cf
from api.test_milestone2 import API, H, _project, _media, _tracks, _cmd

email = f"test_m2p_{uuid.uuid4().hex[:8]}@example.com"
tok = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST P"}).json()["token"]
tok_b = requests.post(f"{API}/auth/register", json={"email": "b" + email, "password": "Passw0rd-123", "displayName": "TEST P"}).json()["token"]
pid = _project(tok, "TEST_M2_probe")
try:
    m = _media(tok, pid)
    t = _tracks(tok, pid)
    requests.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": t["V1"]["id"], "videoId": m["id"]}, headers=H(tok))
    d = _cmd(tok, pid, "Add a fire overlay from 1 to 3 seconds")
    requests.patch(f"{API}/projects/{pid}/timeline/tracks/{t['V2']['id']}", json={"locked": True}, headers=H(tok))
    d = _cmd(tok, pid, "Make the fire more subtle")
    print("LOCKED V2 opacity change:", d["status"], "opacity now", _tracks(tok, pid)["V2"]["clips"][0]["opacity"])
    print("cross-user history:", requests.get(f"{API}/projects/{pid}/history", headers=H(tok_b)).status_code,
          requests.post(f"{API}/projects/{pid}/history/undo", headers=H(tok_b)).status_code)
    with cf.ThreadPoolExecutor(4) as ex:
        codes = list(ex.map(lambda _: requests.post(f"{API}/projects/{pid}/exports", headers=H(tok)).status_code, range(4)))
    print("concurrent export POST codes:", codes)
finally:
    import time; time.sleep(20)
    print("delete", requests.delete(f"{API}/projects/{pid}", headers=H(tok)).status_code)
