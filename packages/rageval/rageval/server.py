"""
``rageval serve``: a local web UI over the same files the CLI reads and writes.

Browse runs and per-item traces, label answers blind, review synthetic golden
candidates, and launch CLI jobs (run / judge / report / compare / calibrate)
in the background. Standard library only; binds to 127.0.0.1.
"""
from __future__ import annotations

import json
import math
import os
import re
import subprocess
import sys
import threading
import time
import webbrowser
from collections import deque
from dataclasses import asdict
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from rageval.calibration import calibration_status, load_labels
from rageval.config import Config, load_scorers
from rageval.dataset import apply_review
from rageval.judges import CRITERIA_DEFS, applicable, load_judgments, panel_verdicts, rubric_hash, verdict_table
from rageval.label import sample_for_labelling, save_label
from rageval.report import item_values
from rageval.runner import load_golden, load_manifest, load_records, resolve_run
from rageval.schema import read_jsonl

STATIC = Path(__file__).parent / 'static'
RUN_RE = re.compile(r'^(baseline:)?[\w.\-]+$')
NAME_RE = re.compile(r'^[\w.\-]+$')
RUN_FILES = {'report.html', 'compare.html', 'report.md', 'compare.md'}


class BadRequest(Exception):
    pass


def _clean(o):
    """JSON for browsers: no NaN/inf, no sets."""
    if isinstance(o, float):
        return None if math.isnan(o) or math.isinf(o) else o
    if isinstance(o, dict):
        return {str(k): _clean(v) for k, v in o.items()}
    if isinstance(o, (list, tuple, set)):
        return [_clean(v) for v in o]
    if hasattr(o, 'item') and callable(o.item):       # numpy scalars
        return _clean(o.item())
    return o


class Job:
    def __init__(self, jid: int, cmd: str, argv: list[str]):
        self.id, self.cmd, self.argv = jid, cmd, argv
        self.log: deque[str] = deque(maxlen=3000)
        self.started = time.time()
        self.finished: float | None = None
        self.returncode: int | None = None
        self.proc: subprocess.Popen | None = None

    def info(self, tail: int = 0) -> dict:
        d = {'id': self.id, 'cmd': self.cmd, 'argv': self.argv[5:], 'started': self.started,
             'finished': self.finished, 'returncode': self.returncode,
             'running': self.returncode is None}
        if tail:
            d['log'] = list(self.log)[-tail:]
        return d


class App:
    def __init__(self, cfg: Config, config_path: str | Path):
        self.cfg = cfg
        self.config_path = str(Path(config_path).resolve())
        self.lock = threading.Lock()          # file writes
        self.jobs: list[Job] = []
        self._scorers = None

    # ── helpers ──────────────────────────────────────────────────────────────
    @property
    def candidates_path(self) -> Path:
        return self.cfg.path(self.cfg.get('synth.candidates', 'candidates.jsonl'))

    def scorers(self):
        if self._scorers is None:
            try:
                self._scorers = load_scorers(self.cfg)
            except Exception as exc:  # noqa: BLE001 - app scorers may need app deps; metrics still work
                print(f'(scorers unavailable: {exc})')
                self._scorers = []
        return self._scorers

    def run_dir(self, ref: str) -> Path:
        if not RUN_RE.match(ref):
            raise BadRequest(f'bad run id: {ref!r}')
        try:
            return resolve_run(self.cfg, ref)
        except FileNotFoundError as exc:
            raise BadRequest(str(exc)) from exc

    def golden(self) -> dict:
        return {g.id: g for g in load_golden(self.cfg.golden_path)}

    # ── runs ─────────────────────────────────────────────────────────────────
    def list_runs(self) -> list[dict]:
        out = []
        for base, prefix in ((self.cfg.runs_dir, ''), (self.cfg.baselines_dir, 'baseline:')):
            if not base.is_dir():
                continue
            for d in base.iterdir():
                if not (d / 'manifest.json').exists():
                    continue
                m = load_manifest(d)
                s = None
                if (d / 'summary.json').exists():
                    s = json.loads((d / 'summary.json').read_text(encoding='utf-8'))
                out.append({
                    'id': prefix + d.name, 'baseline': bool(prefix),
                    'adapter': m.get('adapter'), 'started_at': m.get('started_at'),
                    'finished_at': m.get('finished_at'), 'n_records': m.get('n_records'),
                    'git_sha': m.get('git_sha'), 'model': (m.get('describe') or {}).get('llm_model'),
                    'has_judgments': (d / 'judgments.jsonl').exists(),
                    'has_report': (d / 'report.html').exists(),
                    'has_compare': (d / 'compare.html').exists(),
                    'metrics': {k: v.get('mean') for k, v in (s or {}).get('metrics', {}).items()},
                    'ops': (s or {}).get('ops'),
                })
        out.sort(key=lambda r: r.get('started_at') or '', reverse=True)
        return out

    def run_summary(self, ref: str) -> dict:
        d = self.run_dir(ref)
        s = d / 'summary.json'
        return {'id': ref, 'manifest': load_manifest(d),
                'summary': json.loads(s.read_text(encoding='utf-8')) if s.exists() else None}

    def run_items(self, ref: str) -> dict:
        d = self.run_dir(ref)
        cfg = self.cfg
        golden = self.golden()
        rhash = rubric_hash(cfg.criteria)
        judgments = load_judgments(d)
        table = verdict_table(judgments, cfg.panel, rhash)
        vals = item_values(cfg, d, self.scorers())
        labels = {(lab.item_id, lab.answer_hash): lab for lab in load_labels(cfg.labels_path)}
        items = []
        for rec in sorted(load_records(d), key=lambda r: r.item_id):
            g = golden.get(rec.item_id)
            js = [asdict(j) | {'current': j.judge in cfg.panel and j.rubric_hash == rhash}
                  for j in judgments if j.item_id == rec.item_id and j.answer_hash == rec.answer_hash]
            by_judge = table.get((rec.item_id, rec.answer_hash))
            lab = labels.get((rec.item_id, rec.answer_hash))
            items.append({
                'item': asdict(g) if g else None,
                'record': asdict(rec),
                'judgments': js,
                'panel': panel_verdicts(by_judge, cfg.criteria) if by_judge else None,
                'applicable': [c for c in cfg.criteria if g and applicable(g, rec, c)],
                'metrics': vals.get(rec.item_id, {}),
                'label': asdict(lab) | {'record': None} if lab else None,
            })
        return {'id': ref, 'criteria': cfg.criteria, 'panel': cfg.panel, 'items': items}

    # ── labelling (blind: never any judge output) ────────────────────────────
    def label_queue(self, ref: str, n: int, seed: int) -> dict:
        d = self.run_dir(ref)
        golden = self.golden()
        eligible = [r for r in load_records(d) if not r.response.error and r.item_id in golden]
        todo = sample_for_labelling(self.cfg, d, n, seed)
        total = min(n, len(eligible))
        return {
            'id': ref, 'n': n, 'seed': seed, 'total': total, 'done': total - len(todo),
            'criteria': self.cfg.criteria, 'n_labels': len(load_labels(self.cfg.labels_path)),
            'calibration_status': calibration_status(self.cfg)[1],
            'items': [{
                'item': asdict(item),
                'answer_hash': rec.answer_hash,
                'answer': rec.response.answer,
                'contexts': [asdict(c) for c in rec.response.contexts],
                'tool_calls': rec.response.tool_calls,
                'applicable': [c for c in self.cfg.criteria if applicable(item, rec, c)],
            } for item, rec in todo],
        }

    def save_label(self, ref: str, body: dict) -> dict:
        d = self.run_dir(ref)
        item = self.golden().get(body.get('item_id'))
        rec = next((r for r in load_records(d) if r.item_id == body.get('item_id')), None)
        if item is None or rec is None:
            raise BadRequest('unknown item')
        if rec.answer_hash != body.get('answer_hash'):
            raise BadRequest('the answer changed since it was shown; reload')
        given = body.get('verdicts') or {}
        verdicts = {}
        for c in self.cfg.criteria:
            v = given.get(c)
            if v not in (True, False, None):
                raise BadRequest(f'verdict for {c} must be true, false or null')
            verdicts[c] = v if applicable(item, rec, c) else None
        with self.lock:
            lab = save_label(self.cfg, item, rec, verdicts, str(body.get('note') or '').strip(),
                             str(body.get('labeler') or '').strip())
        return {'ok': True, 'label': asdict(lab) | {'record': None}}

    # ── golden candidates ────────────────────────────────────────────────────
    def candidates(self) -> dict:
        rows = read_jsonl(self.candidates_path)
        counts: dict[str, int] = {}
        for r in rows:
            counts[r.get('status', '?')] = counts.get(r.get('status', '?'), 0) + 1
        return {'path': str(self.candidates_path), 'counts': counts,
                'golden_n': len(read_jsonl(self.cfg.golden_path)),
                'rows': [r | {'idx': i} for i, r in enumerate(rows) if r.get('status') != 'unusable']}

    def review(self, idx: int, body: dict) -> dict:
        edits = body.get('edits') or {}
        if not isinstance(edits, dict) or ('must_include' in edits and not isinstance(edits['must_include'], list)):
            raise BadRequest('edits must be an object; must_include a list')
        with self.lock:
            rows = read_jsonl(self.candidates_path)
            if not 0 <= idx < len(rows):
                raise BadRequest(f'no candidate {idx}')
            try:
                row = apply_review(rows, idx, body.get('action'), edits,
                                   self.candidates_path, self.cfg.golden_path)
            except ValueError as exc:
                raise BadRequest(str(exc)) from exc
        return {'ok': True, 'row': row | {'idx': idx}}

    # ── background CLI jobs ──────────────────────────────────────────────────
    def _job_args(self, cmd: str, a: dict) -> list[str]:
        def run_ref(key):
            v = str(a.get(key) or '')
            self.run_dir(v)                   # validates and checks it exists
            return v

        def name(key, required=True):
            v = str(a.get(key) or '').strip()
            if not v and not required:
                return None
            if not NAME_RE.match(v):
                raise BadRequest(f'bad {key}: {v!r}')
            return v

        if cmd == 'run':
            out = ['run']
            adapter = name('adapter', required=False)
            if adapter:
                if adapter not in (self.cfg.get('adapters') or {}):
                    raise BadRequest(f'unknown adapter {adapter}')
                out += ['--adapter', adapter]
            if a.get('limit'):
                out += ['--limit', str(int(a['limit']))]
            rid = name('run_id', required=False)
            if rid:
                out += ['--run-id', rid]
            out += ['--no-judge'] * bool(a.get('no_judge')) + ['--retry-errors'] * bool(a.get('retry_errors'))
            return out
        if cmd in ('judge', 'report', 'agreement'):
            return [cmd, run_ref('run')]
        if cmd == 'compare':
            return ['compare', run_ref('baseline'), run_ref('candidate')] + ['--no-judge'] * bool(a.get('no_judge'))
        if cmd == 'baseline':
            return ['baseline', run_ref('run'), name('name')]
        if cmd == 'calibrate':
            return ['calibrate']
        raise BadRequest(f'unknown job command: {cmd!r}')

    def start_job(self, body: dict) -> dict:
        cmd = str(body.get('cmd') or '')
        args = self._job_args(cmd, body.get('args') or {})
        with self.lock:
            if any(j.returncode is None for j in self.jobs):
                raise BadRequest('a job is already running (they share the OpenRouter budget)')
            job = Job(len(self.jobs) + 1, cmd,
                      [sys.executable, '-m', 'rageval.cli', '-c', self.config_path, *args])
            self.jobs.append(job)
        env = os.environ | {'PYTHONIOENCODING': 'utf-8', 'PYTHONUNBUFFERED': '1'}
        job.proc = subprocess.Popen(job.argv, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    stdin=subprocess.DEVNULL, env=env, cwd=os.getcwd(),
                                    text=True, encoding='utf-8', errors='replace')
        threading.Thread(target=self._pump, args=(job,), daemon=True).start()
        return job.info()

    @staticmethod
    def _pump(job: Job) -> None:
        for line in job.proc.stdout:
            job.log.append(line.rstrip('\n'))
        job.returncode = job.proc.wait()
        job.finished = time.time()
        job.log.append(f'[exit {job.returncode}]')

    def stop_job(self, jid: int) -> dict:
        job = self.job(jid)
        if job.proc and job.returncode is None:
            job.proc.terminate()
        return job.info()

    def job(self, jid: int) -> Job:
        if not 1 <= jid <= len(self.jobs):
            raise BadRequest(f'no job {jid}')
        return self.jobs[jid - 1]

    def config_info(self) -> dict:
        return {'name': self.cfg.name, 'criteria': self.cfg.criteria, 'panel': self.cfg.panel,
                'criteria_defs': {c: CRITERIA_DEFS.get(c, '') for c in self.cfg.criteria},
                'adapters': sorted(self.cfg.get('adapters') or {}),
                'default_adapter': self.cfg.get('default_adapter'),
                'labeler': os.environ.get('RAGEVAL_LABELER', ''),
                'config_path': self.config_path,
                'calibration_status': calibration_status(self.cfg)[1]}


def make_handler(app: App):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):     # keep the terminal quiet
            pass

        def _send(self, status, body: bytes, ctype: str):
            self.send_response(status)
            self.send_header('Content-Type', ctype)
            self.send_header('Content-Length', str(len(body)))
            self.send_header('Cache-Control', 'no-store')
            self.end_headers()
            self.wfile.write(body)

        def _json(self, obj, status=HTTPStatus.OK):
            self._send(status, json.dumps(_clean(obj), ensure_ascii=False).encode('utf-8'),
                       'application/json; charset=utf-8')

        def _body(self) -> dict:
            n = int(self.headers.get('Content-Length') or 0)
            try:
                d = json.loads(self.rfile.read(n) or b'{}')
            except json.JSONDecodeError as exc:
                raise BadRequest('invalid JSON body') from exc
            if not isinstance(d, dict):
                raise BadRequest('body must be a JSON object')
            return d

        def _dispatch(self, method: str):
            # DNS-rebinding guard: only answer to the loopback names we bound.
            if urlparse(f"//{self.headers.get('Host', '')}").hostname not in ('127.0.0.1', 'localhost'):
                return self._json({'error': 'bad Host header'}, HTTPStatus.FORBIDDEN)
            url = urlparse(self.path)
            q = {k: v[-1] for k, v in parse_qs(url.query).items()}
            parts = [p for p in url.path.split('/') if p]
            try:
                if method == 'GET' and not parts:
                    return self._send(HTTPStatus.OK, (STATIC / 'index.html').read_bytes(),
                                      'text/html; charset=utf-8')
                if method == 'GET' and len(parts) == 3 and parts[0] == 'files' and parts[2] in RUN_FILES:
                    p = app.run_dir(parts[1]) / parts[2]
                    if not p.exists():
                        raise BadRequest(f'{parts[2]} not written yet')
                    ctype = 'text/html' if p.suffix == '.html' else 'text/plain'
                    return self._send(HTTPStatus.OK, p.read_bytes(), f'{ctype}; charset=utf-8')
                if not parts or parts[0] != 'api':
                    return self._json({'error': 'not found'}, HTTPStatus.NOT_FOUND)
                r = parts[1:]
                if method == 'GET':
                    if r == ['config']:
                        return self._json(app.config_info())
                    if r == ['runs']:
                        return self._json(app.list_runs())
                    if len(r) == 2 and r[0] == 'runs':
                        return self._json(app.run_summary(r[1]))
                    if len(r) == 3 and r[0] == 'runs' and r[2] == 'items':
                        return self._json(app.run_items(r[1]))
                    if len(r) == 2 and r[0] == 'label':
                        return self._json(app.label_queue(r[1], int(q.get('n', 50)), int(q.get('seed', 0))))
                    if r == ['candidates']:
                        return self._json(app.candidates())
                    if r == ['jobs']:
                        return self._json([j.info() for j in reversed(app.jobs)])
                    if len(r) == 2 and r[0] == 'jobs':
                        return self._json(app.job(int(r[1])).info(tail=int(q.get('tail', 400))))
                if method == 'POST':
                    if len(r) == 2 and r[0] == 'label':
                        return self._json(app.save_label(r[1], self._body()))
                    if len(r) == 2 and r[0] == 'candidates':
                        return self._json(app.review(int(r[1]), self._body()))
                    if r == ['jobs']:
                        return self._json(app.start_job(self._body()))
                    if len(r) == 3 and r[0] == 'jobs' and r[2] == 'stop':
                        return self._json(app.stop_job(int(r[1])))
                return self._json({'error': 'not found'}, HTTPStatus.NOT_FOUND)
            except (BadRequest, ValueError) as exc:
                return self._json({'error': str(exc)}, HTTPStatus.BAD_REQUEST)
            except Exception as exc:  # noqa: BLE001 - surface it in the UI instead of a dropped socket
                return self._json({'error': f'{type(exc).__name__}: {exc}'}, HTTPStatus.INTERNAL_SERVER_ERROR)

        def do_GET(self):
            self._dispatch('GET')

        def do_POST(self):
            # Same-origin only: a page on another site must not be able to drive this server.
            origin = self.headers.get('Origin')
            host = self.headers.get('Host', '')
            if origin and urlparse(origin).netloc != host:
                return self._json({'error': 'cross-origin request refused'}, HTTPStatus.FORBIDDEN)
            self._dispatch('POST')

    return Handler


def make_server(cfg: Config, config_path, host: str = '127.0.0.1', port: int = 8765) -> ThreadingHTTPServer:
    app = App(cfg, config_path)
    srv = ThreadingHTTPServer((host, port), make_handler(app))
    srv.daemon_threads = True
    # App scorers can import the whole app (~20 s); load them before the first trace view.
    threading.Thread(target=app.scorers, daemon=True).start()
    return srv


def serve(cfg: Config, config_path, port: int = 8765, open_browser: bool = True) -> None:
    srv = make_server(cfg, config_path, port=port)
    url = f'http://127.0.0.1:{srv.server_address[1]}/'
    print(f'rageval UI for "{cfg.name}" at {url}  (Ctrl+C to stop)')
    if open_browser:
        threading.Timer(0.5, webbrowser.open, args=(url,)).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print('stopped')
    finally:
        srv.server_close()
