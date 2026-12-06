"""Delete only the project recorded by test_transition_titles.py after manual UI review."""
import json
import os
from pathlib import Path

import requests

state_file = Path('/tmp/transition_title_review.json')
state = json.loads(state_file.read_text())
base = os.environ['REACT_APP_BACKEND_URL'].rstrip('/')
session = requests.Session()
session.headers['Authorization'] = 'Bearer ' + state['token']
url = base + '/api/projects/' + state['pid']
response = session.delete(url)
assert response.status_code == 204, response.text
assert session.get(url).status_code == 404
print('PASS cleanup: deleted test-owned project', state['pid'], 'and GET verified 404')
state_file.unlink()