# Creates a TEST_ user + EMPTY project (7 tracks) for Step 2 UI testing; prints token/pid as JSON
import json, uuid, requests
from api.test_milestone2 import API, H, _project

email = f"test_ui_s2_{uuid.uuid4().hex[:8]}@example.com"
tok = requests.post(f"{API}/auth/register", json={"email": email, "password": "Passw0rd-123", "displayName": "TEST UI S2"}).json()["token"]
pid = _project(tok, "TEST_UI_Step2")
print(json.dumps({"email": email, "token": tok, "pid": pid}))
