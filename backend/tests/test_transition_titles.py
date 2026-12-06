"""Public-API regression for dissolve compositing, title layout, font serving and export persistence."""
import json
import os
from pathlib import Path
import subprocess
import time

import numpy as np
import pytest
import requests

BASE = os.environ['REACT_APP_BACKEND_URL'].rstrip('/')
FFMPEG = '/root/tools/ffmpeg/ffmpeg'
STATE = Path('/tmp/transition_title_review.json')


def frame(path, at):
    raw = subprocess.run([FFMPEG, '-loglevel', 'error', '-ss', str(at), '-i', str(path),
                          '-frames:v', '1', '-pix_fmt', 'rgb24', '-f', 'rawvideo', 'pipe:1'],
                         check=True, capture_output=True).stdout
    return np.frombuffer(raw, dtype=np.uint8).reshape(180, 320, 3)


@pytest.fixture(scope='module')
def rendered(tmp_path_factory):
    s = requests.Session()
    auth = s.post(BASE + '/api/auth/login', json={'email': 'demo@copilot.dev', 'password': 'Demo!2345'})
    if auth.status_code != 200:
        pytest.skip('Demo authentication failed')
    s.headers['Authorization'] = 'Bearer ' + auth.json()['token']
    directory = tmp_path_factory.mktemp('transition_titles')
    r = s.post(BASE + '/api/projects', json={'name': 'TEST_transition_title_review', 'width': 320, 'height': 180, 'frameRate': 30})
    assert r.status_code == 201, r.text
    pid = r.json()['id']
    api = BASE + '/api/projects/' + pid
    state = {'pid': pid, 'token': auth.json()['token'], 'api': api}
    try:
        tracks = s.get(api + '/timeline').json()['tracks']
        v1 = next(t['id'] for t in tracks if t['name'] == 'V1')
        clips = []
        for color in ('red', 'blue'):
            path = directory / (color + '.mp4')
            subprocess.run([FFMPEG, '-y', '-loglevel', 'error', '-f', 'lavfi', '-i',
                            f'color={color}:s=320x180:r=30:d=3', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', str(path)], check=True)
            with path.open('rb') as f:
                media = s.post(api + '/media', files={'file': ('TEST_' + path.name, f, 'video/mp4')})
            assert media.status_code == 201, media.text
            clip = s.post(api + '/timeline/clips', json={'trackId': v1, 'videoId': media.json()['id']})
            assert clip.status_code == 201, clip.text
            clips.append(clip.json())
        operations = [{'operation': 'ADD_TRANSITION', 'transition': 'cross_dissolve',
                       'from_clip_id': clips[0]['id'], 'to_clip_id': clips[1]['id'], 'duration_sec': 1}]
        positions = [('top', .2), ('center', 1), ('bottom', 1.8), ('lower-third', 4.3)]
        operations += [{'operation': 'ADD_TEXT', 'text': 'TEST TITLE', 'start_sec': at,
                        'duration_sec': .6, 'font_size': 96, 'color': '#00ff00', 'position': pos}
                       for pos, at in positions]
        operations += [{'operation': 'ADD_EFFECT', 'effect': kind, 'start_sec': start, 'end_sec': end, 'opacity': .7}
                       for kind, start, end in [('fire', .8, 1.6), ('smoke', 4.2, 5.2)]]
        edit = s.post(api + '/edits', json={'operations': operations})
        assert edit.status_code == 200, edit.text
        timeline = s.get(api + '/timeline').json()
        assert len([c for t in timeline['tracks'] for c in t['clips'] if c.get('effectType') == 'text.title']) == 4
        state['timeline'] = timeline
        job = s.post(api + '/exports')
        assert job.status_code == 201, job.text
        jid = job.json()['id']
        for _ in range(180):
            current = next(j for j in s.get(api + '/exports').json() if j['id'] == jid)
            if current['status'] in ('FAILED', 'COMPLETED'):
                break
            time.sleep(1)
        assert current['status'] == 'COMPLETED', current
        url = s.get(api + f'/exports/{jid}/download-url').json()['url']
        response = s.get(BASE + url)
        assert response.status_code == 200 and response.headers['content-type'].startswith('video/mp4')
        output = directory / 'render.mp4'
        output.write_bytes(response.content)
        state.update(output=str(output), jid=jid)
        STATE.write_text(json.dumps(state))
        yield state
    finally:
        if os.environ.get('KEEP_TEST_PROJECT') != '1':
            assert s.delete(api).status_code == 204
            assert s.get(api).status_code == 404


def test_title_font():
    r = requests.get(BASE + '/api/assets/title-font')
    assert r.status_code == 200
    assert r.headers['content-type'].startswith('font/ttf')
    assert r.content[:4] == b'\x00\x01\x00\x00'


def test_export_has_mixed_pixels(rendered):
    rgb = frame(rendered['output'], 3.5)[90, 160].astype(int)
    print('midpoint RGB', rgb)
    assert rgb[0] > 60 and rgb[2] > 60


def test_dissolve_is_normalized_not_darkened(rendered):
    rgb = frame(rendered['output'], 3.5)[90, 160].astype(int)
    assert abs(int(rgb[0]) - int(rgb[2])) < 20 and rgb[0] + rgb[2] > 225, f'Not 50/50 red/blue: {rgb}'


@pytest.mark.parametrize('position,at,yrange', [('top', .5, (10, 35)), ('center', 1.3, (70, 110)),
                                               ('bottom', 2.1, (145, 175)), ('lower-third', 4.6, (125, 155))])
def test_export_title_position_and_color(rendered, position, at, yrange):
    f = frame(rendered['output'], at).astype(int)
    y, x = np.where((f[:, :, 1] > 180) & (f[:, :, 1] > f[:, :, 0] + 80) & (f[:, :, 1] > f[:, :, 2] + 80))
    assert len(x) > 15, position
    print(position, 'title bbox', int(x.min()), int(y.min()), int(x.max()), int(y.max()))
    assert yrange[0] <= y.mean() <= yrange[1]
    if position == 'lower-third':
        assert x.min() < 40


def test_title_absent_outside_timing(rendered):
    f = frame(rendered['output'], 2.7).astype(int)
    assert not np.any((f[:, :, 1] > 180) & (f[:, :, 1] > f[:, :, 0] + 80))