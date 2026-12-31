"""The local web UI's JSON API, against the toy example."""
import json
import threading
import time
import urllib.error
import urllib.request

import pytest
from rageval.config import build_adapter
from rageval.judges import judge_run
from rageval.runner import run
from rageval.schema import read_jsonl, write_jsonl
from rageval.server import make_server

quiet = lambda *a, **k: None


@pytest.fixture
def srv(toy_cfg, fake_client):
    d = run(toy_cfg, build_adapter(toy_cfg, 'toy'), run_id='good', log=quiet)
    judge_run(toy_cfg, d, fake_client, log=quiet)
    s = make_server(toy_cfg, toy_cfg.root / 'rageval.yaml', port=0)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    yield f'http://127.0.0.1:{s.server_address[1]}', toy_cfg
    s.shutdown()
    s.server_close()


def call(base, path, body=None, headers=None):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, headers={'Content-Type': 'application/json', **(headers or {})})
    try:
        with urllib.request.urlopen(req) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read())


def test_index_and_runs(srv):
    base, _ = srv
    with urllib.request.urlopen(base + '/') as r:
        assert b'rageval' in r.read()
    st, runs = call(base, '/api/runs')
    assert st == 200 and [r['id'] for r in runs] == ['good']
    assert runs[0]['has_judgments']
    st, data = call(base, '/api/runs/good/items')
    assert st == 200 and len(data['items']) == 10
    x = data['items'][0]
    assert x['record']['response']['answer'] and x['judgments'] and x['panel']
    assert all(j['current'] for j in x['judgments'])


def test_bad_run_ids_are_rejected(srv):
    base, _ = srv
    assert call(base, '/api/runs/..%2F..%2Fetc/items')[0] == 400
    assert call(base, '/api/runs/nope/items')[0] == 400
    st, d = call(base, '/api/jobs', {'cmd': 'judge', 'args': {'run': 'good; rm -rf /'}})
    assert st == 400 and 'bad run id' in d['error']
    assert call(base, '/api/jobs', {'cmd': 'shell', 'args': {}})[0] == 400


def test_cross_origin_post_refused(srv):
    base, _ = srv
    st, _ = call(base, '/api/jobs', {'cmd': 'calibrate'}, headers={'Origin': 'http://evil.example'})
    assert st == 403


def test_label_is_blind_and_saves(srv):
    base, cfg = srv
    st, q = call(base, '/api/label/good?n=5')
    assert st == 200 and q['total'] == 5 and q['done'] == 0 and len(q['items']) == 5
    blob = json.dumps(q).lower()
    assert 'judge' not in blob and 'reasoning' not in blob and 'verdict' not in blob
    x = q['items'][0]
    verdicts = {c: True for c in x['applicable']} | {'appropriate_refusal': True}
    st, _ = call(base, '/api/label/good', {'item_id': x['item']['id'], 'answer_hash': x['answer_hash'],
                                           'verdicts': verdicts, 'note': 'ok', 'labeler': 'me'})
    assert st == 200
    lab = json.loads(cfg.labels_path.read_text(encoding='utf-8').splitlines()[0])
    assert lab['labeler'] == 'me' and lab['record']['response']['answer']
    # inapplicable criteria are forced to null whatever the client sent
    assert all(v is None for c, v in lab['verdicts'].items() if c not in x['applicable'])
    st, q2 = call(base, '/api/label/good?n=5')
    assert q2['done'] == 1 and len(q2['items']) == 4
    # a stale answer hash is refused
    assert call(base, '/api/label/good', {'item_id': x['item']['id'], 'answer_hash': 'x', 'verdicts': {}})[0] == 400


def test_review_accept_with_edits_and_reject(srv):
    base, cfg = srv
    cpath = cfg.path('candidates.jsonl')
    item = lambda i: {'id': f'synth-{i}', 'question': f'q{i}?', 'reference_answer': 'r', 'must_include': ['a'],
                      'relevant_sources': [], 'category': 'general', 'tags': ['synthetic'], 'answerable': True, 'meta': {}}
    write_jsonl(cpath, [{'status': 'pending', 'source_chunk': f'c{i}', 'source': 's', 'passage': 'p',
                         'generator': 'g', 'item': item(i)} for i in range(2)] + [{'status': 'unusable', 'source_chunk': 'c9'}])
    n_golden = len(read_jsonl(cfg.golden_path))
    st, d = call(base, '/api/candidates')
    assert d['counts'] == {'pending': 2, 'unusable': 1} and len(d['rows']) == 2
    st, _ = call(base, '/api/candidates/0', {'action': 'accept',
                                             'edits': {'question': 'Edited?', 'must_include': ['x', ' ', 'y']}})
    assert st == 200
    assert call(base, '/api/candidates/1', {'action': 'reject'})[0] == 200
    assert call(base, '/api/candidates/1', {'action': 'accept'})[0] == 400    # no longer pending
    rows = read_jsonl(cpath)
    assert [r['status'] for r in rows] == ['accepted', 'rejected', 'unusable']
    golden = read_jsonl(cfg.golden_path)
    assert len(golden) == n_golden + 1
    assert golden[-1]['question'] == 'Edited?' and golden[-1]['must_include'] == ['x', 'y']


def test_report_job_runs_cli_in_background(srv):
    base, cfg = srv
    st, j = call(base, '/api/jobs', {'cmd': 'report', 'args': {'run': 'good'}})
    assert st == 200 and j['argv'] == ['report', 'good']
    for _ in range(120):
        st, j = call(base, f"/api/jobs/{j['id']}")
        if not j['running']:
            break
        time.sleep(0.5)
    assert j['returncode'] == 0, '\n'.join(j['log'])
    assert (cfg.runs_dir / 'good' / 'report.html').exists()
    with urllib.request.urlopen(base + '/files/good/report.html') as r:
        assert r.status == 200
