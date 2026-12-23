from fastapi.testclient import TestClient
from app.main import app


def test_config_endpoint():
    client = TestClient(app)
    r = client.get('/api/v1/config')
    assert r.status_code == 200
    data = r.json()
    assert 'providers' in data
    assert data['default_provider']
    ids = {p['id'] for p in data['providers']}
    assert 'openrouter' in ids
    assert 'openai' in ids
