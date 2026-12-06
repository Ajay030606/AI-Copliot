"""End-to-end proof for true dissolve blending and exported titles."""
import os
import subprocess
import tempfile
import time

import requests


BASE = os.environ["REACT_APP_BACKEND_URL"].rstrip(":/")
API = BASE + "/api"
FFMPEG = "/root/tools/ffmpeg/ffmpeg"
SESSION = requests.Session()
CREATED = []


def make_color(path, color):
    subprocess.run([
        FFMPEG, "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"color={color}:s=320x180:r=30:d=3",
        "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-shortest", "-c:v", "libx264", "-pix_fmt", "yuv420p",
        "-c:a", "aac", path,
    ], check=True)


def upload(pid, path):
    with open(path, "rb") as stream:
        response = SESSION.post(f"{API}/projects/{pid}/media", files={"file": (os.path.basename(path), stream, "video/mp4")})
    response.raise_for_status()
    return response.json()["id"]


def edit(pid, operations):
    response = SESSION.post(f"{API}/projects/{pid}/edits", json={"operations": operations})
    assert response.status_code == 200, response.text


def pixel(path, at):
    result = subprocess.run([
        FFMPEG, "-loglevel", "error", "-ss", str(at), "-i", path, "-vf", "crop=1:1:160:90,format=rgb24",
        "-frames:v", "1", "-f", "rawvideo", "pipe:1",
    ], check=True, capture_output=True)
    return tuple(result.stdout[:3])


def brightest(path, at):
    result = subprocess.run([
        FFMPEG, "-loglevel", "error", "-ss", str(at), "-i", path, "-vf", "crop=320:70:0:0,format=rgb24",
        "-frames:v", "1", "-f", "rawvideo", "pipe:1",
    ], check=True, capture_output=True)
    data = result.stdout
    return max(sum(data[i:i + 3]) for i in range(0, len(data) - 2, 3))


def main():
    login = SESSION.post(f"{API}/auth/login", json={"email": "demo@copilot.dev", "password": "Demo!2345"})
    login.raise_for_status()
    SESSION.headers["Authorization"] = "Bearer " + login.json()["token"]
    with tempfile.TemporaryDirectory() as directory:
        red, blue = os.path.join(directory, "red.mp4"), os.path.join(directory, "blue.mp4")
        make_color(red, "red")
        make_color(blue, "blue")
        project = SESSION.post(f"{API}/projects", json={"name": "TEST dissolve and title", "width": 320, "height": 180, "frameRate": 30}).json()
        pid = project["id"]
        CREATED.append(pid)
        tracks = {track["name"]: track["id"] for track in SESSION.get(f"{API}/projects/{pid}/timeline").json()["tracks"]}
        red_id, blue_id = upload(pid, red), upload(pid, blue)
        first = SESSION.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": tracks["V1"], "videoId": red_id}).json()
        second = SESSION.post(f"{API}/projects/{pid}/timeline/clips", json={"trackId": tracks["V1"], "videoId": blue_id}).json()
        edit(pid, [
            {"operation": "ADD_TRANSITION", "transition": "cross_dissolve", "from_clip_id": first["id"], "to_clip_id": second["id"], "duration_sec": 1},
            {"operation": "ADD_TEXT", "text": "EXPORT TITLE", "start_sec": 0.4, "duration_sec": 1.2, "font_size": 54, "color": "white", "position": "top"},
        ])
        job = SESSION.post(f"{API}/projects/{pid}/exports").json()
        for _ in range(180):
            time.sleep(1)
            current = next(item for item in SESSION.get(f"{API}/projects/{pid}/exports").json() if item["id"] == job["id"])
            if current["status"] in ("COMPLETED", "FAILED"):
                break
        assert current["status"] == "COMPLETED", current
        url = SESSION.get(f"{API}/projects/{pid}/exports/{job['id']}/download-url").json()["url"]
        rendered = SESSION.get(BASE + url).content
        output = os.path.join(directory, "result.mp4")
        with open(output, "wb") as stream:
            stream.write(rendered)

        start, middle, end = pixel(output, 3.03), pixel(output, 3.50), pixel(output, 3.97)
        print("dissolve RGB:", start, middle, end)
        assert start[0] > start[2] * 2, start
        assert abs(middle[0] - middle[2]) < 20 and middle[0] + middle[2] > 225, middle
        assert end[2] > end[0] * 2, end
        during, after = brightest(output, 1.0), brightest(output, 2.2)
        print("title brightness:", during, after)
        assert during > after + 250, (during, after)


if __name__ == "__main__":
    try:
        main()
        print("RESULT PASS")
    finally:
        for project_id in CREATED:
            SESSION.delete(f"{API}/projects/{project_id}")