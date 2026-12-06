# Auth regression: login, register, duplicate register, /me, authenticated project list, CORS preflight
import os
import uuid
import pytest
import requests

def _base():
    url = os.environ.get("REACT_APP_BACKEND_URL")
    if not url:
        for line in open("/app/frontend/.env"):
            if line.startswith("REACT_APP_BACKEND_URL="):
                url = line.split("=", 1)[1].strip()
    return url.rstrip("/")

BASE_URL = _base()
ORIGIN = {"Origin": BASE_URL}
DEMO = {"email": "demo@copilot.dev", "password": "Demo!2345"}


@pytest.fixture(scope="module")
def s():
    x = requests.Session()
    x.headers.update({"Content-Type": "application/json", **ORIGIN})
    return x


@pytest.fixture(scope="module")
def reg_user():
    return {"email": f"test_{uuid.uuid4().hex[:10]}@example.com", "password": "TestPass123", "displayName": "TEST_User"}


# Login
def test_demo_login(s):
    r = s.post(f"{BASE_URL}/api/auth/login", json=DEMO)
    assert r.status_code == 200, r.text
    d = r.json()
    assert d["user"]["email"] == DEMO["email"] and isinstance(d["token"], str) and d["token"]


def test_login_wrong_password(s):
    r = s.post(f"{BASE_URL}/api/auth/login", json={"email": DEMO["email"], "password": "wrong-pass"})
    assert r.status_code == 401
    assert r.json()["message"] == "Invalid email or password"
    # reset the failure counter with a good login
    assert s.post(f"{BASE_URL}/api/auth/login", json=DEMO).status_code == 200


def test_login_case_insensitive_email(s):
    r = s.post(f"{BASE_URL}/api/auth/login", json={"email": "DEMO@Copilot.dev", "password": DEMO["password"]})
    assert r.status_code == 200


def test_login_unknown_email(s):
    r = s.post(f"{BASE_URL}/api/auth/login", json={"email": f"nobody_{uuid.uuid4().hex[:6]}@example.com", "password": "x12345678"})
    assert r.status_code == 401


def test_login_invalid_payload(s):
    r = s.post(f"{BASE_URL}/api/auth/login", json={"email": "not-an-email", "password": ""})
    assert r.status_code == 400


# Register
def test_register_and_me(s, reg_user):
    r = s.post(f"{BASE_URL}/api/auth/register", json=reg_user)
    assert r.status_code == 201, r.text
    d = r.json()
    assert d["user"]["email"] == reg_user["email"]
    assert d["user"]["displayName"] == "TEST_User"
    me = s.get(f"{BASE_URL}/api/auth/me", headers={"Authorization": f"Bearer {d['token']}"})
    assert me.status_code == 200 and me.json()["email"] == reg_user["email"]
    # new account can log in
    lr = s.post(f"{BASE_URL}/api/auth/login", json={"email": reg_user["email"], "password": reg_user["password"]})
    assert lr.status_code == 200


def test_register_duplicate(s, reg_user):
    r = s.post(f"{BASE_URL}/api/auth/register", json={**reg_user, "email": reg_user["email"].upper()})
    assert r.status_code == 409
    assert "already exists" in r.json()["message"]


def test_register_short_password(s):
    r = s.post(f"{BASE_URL}/api/auth/register", json={"email": f"test_{uuid.uuid4().hex[:8]}@example.com", "password": "short", "displayName": "TEST_x"})
    assert r.status_code == 400


def test_register_missing_name(s):
    r = s.post(f"{BASE_URL}/api/auth/register", json={"email": f"test_{uuid.uuid4().hex[:8]}@example.com", "password": "TestPass123", "displayName": ""})
    assert r.status_code == 400


# Authenticated calls
def test_me_requires_token(s):
    assert requests.get(f"{BASE_URL}/api/auth/me").status_code == 401


def test_projects_list_with_token(s):
    tok = s.post(f"{BASE_URL}/api/auth/login", json=DEMO).json()["token"]
    r = s.get(f"{BASE_URL}/api/projects", headers={"Authorization": f"Bearer {tok}"})
    assert r.status_code == 200, r.text
    body = r.json()
    items = body if isinstance(body, list) else body.get("content", body.get("items", []))
    names = [p.get("name") for p in items]
    assert "Copilot demo" in names, names


def test_cors_preflight_login():
    r = requests.options(f"{BASE_URL}/api/auth/login", headers={
        "Origin": BASE_URL, "Access-Control-Request-Method": "POST",
        "Access-Control-Request-Headers": "content-type"})
    assert r.status_code == 200
    assert r.headers.get("Access-Control-Allow-Origin") == BASE_URL
