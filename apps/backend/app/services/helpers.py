"""
Shared constants, lookup tables, and utility functions used across routers.
"""
import os
import re
import sys
from datetime import date, timedelta
from pathlib import Path

import requests as http
from dotenv import load_dotenv
from fastapi import HTTPException
from sqlalchemy.orm import Session

load_dotenv()

# ── Paths ─────────────────────────────────────────────────────────────────────
# helpers.py lives at apps/backend/app/services/helpers.py
STATIC_DIR = Path(__file__).parents[3] / 'api' / 'static'
REPO_ROOT   = Path(__file__).parents[4]

# Ensure ml_service is importable
_repo_str = str(REPO_ROOT)
if _repo_str not in sys.path:
    sys.path.insert(0, _repo_str)

# ── External API keys ─────────────────────────────────────────────────────────
PERENUAL_KEY         = os.getenv('PERENUAL_API_KEY', '')
PERMAPEOPLE_KEY_ID   = os.getenv('X-Permapeople-Key-Id', '')
PERMAPEOPLE_KEY_SECRET = os.getenv('X-Permapeople-Key-Secret', '')

# ── Frost dates keyed by USDA zone number (strip letter suffix) ───────────────
FROST_DATES = {
    '1':  ('Jun 15', 'Aug 15'), '2':  ('Jun 1',  'Sep 1'),
    '3':  ('May 15', 'Sep 15'), '4':  ('May 1',  'Oct 1'),
    '5':  ('Apr 15', 'Oct 15'), '6':  ('Apr 1',  'Oct 31'),
    '7':  ('Mar 15', 'Nov 15'), '8':  ('Feb 15', 'Dec 1'),
    '9':  ('Jan 31', 'Dec 15'), '10': ('rare',   'rare'),
    '11': ('none',   'none'),   '12': ('none',   'none'),
    '13': ('none',   'none'),
}

# ── WMO weather interpretation codes ─────────────────────────────────────────
WMO = {
    0: 'Clear sky', 1: 'Mainly clear', 2: 'Partly cloudy', 3: 'Overcast',
    45: 'Fog', 48: 'Icy fog',
    51: 'Light drizzle', 53: 'Drizzle', 55: 'Heavy drizzle',
    61: 'Light rain', 63: 'Rain', 65: 'Heavy rain',
    71: 'Light snow', 73: 'Snow', 75: 'Heavy snow', 77: 'Snow grains',
    80: 'Light showers', 81: 'Showers', 82: 'Heavy showers',
    85: 'Snow showers', 86: 'Heavy snow showers',
    95: 'Thunderstorm', 96: 'Thunderstorm w/ hail', 99: 'Thunderstorm w/ heavy hail',
}


# ── Plant names ───────────────────────────────────────────────────────────────

def is_kind_of(name: str, kind: str) -> bool:
    """Whether a plant name is a sort of `kind`: 'Cherry Tomato' and 'Tomato (Roma)' are
    both tomatoes, but a 'Potato Bean' isn't a potato."""
    name = re.split(r'[(,]', name)[0].strip()
    return re.search(rf'\b{re.escape(kind)}(e?s)?$', name, re.IGNORECASE) is not None


# ── Generic helpers ───────────────────────────────────────────────────────────

def get_or_404(db: Session, model, id: int):
    obj = db.get(model, id)
    if obj is None:
        raise HTTPException(status_code=404, detail=f'{model.__name__} {id} not found')
    return obj


def parse_date(value: str) -> date:
    try:
        return date.fromisoformat(value)
    except (TypeError, ValueError):
        raise HTTPException(status_code=400, detail='date must be YYYY-MM-DD')


def get_season(today: date) -> tuple[str, str]:
    m, d = today.month, today.day
    if (m == 12 and d >= 21) or m in (1, 2) or (m == 3 and d < 20):
        return 'Winter', '❄️'
    if (m == 3 and d >= 20) or m in (4, 5) or (m == 6 and d < 21):
        return 'Spring', '🌸'
    if (m == 6 and d >= 21) or m in (7, 8) or (m == 9 and d < 22):
        return 'Summer', '☀️'
    return 'Fall', '🍂'


def record_watering_event(db: Session, garden_id: int | None, bed_id: int | None,
                          amount: str | None, source: str, day: date):
    """Append a WateringEvent row for the ML flywheel. `day` is the gardener's date, not
    the server's: evenings west of UTC are already tomorrow here. No-op without a garden_id
    (e.g. a canvas-only plant not tied to a garden). Returns the row, if any.
    Caller commits."""
    from ..db.models import WateringEvent
    if not garden_id:
        return None
    event = WateringEvent(garden_id=garden_id, bed_id=bed_id, event_date=day,
                          amount=amount, source=source)
    db.add(event)
    return event


def apply_rain_as_watering(db: Session, garden, lookback_days: int = 7) -> int:
    """Credit every planted bed in the garden with a watering on days when
    enough rain fell. Returns the number of WateringEvent rows created.

    Rain the gardener didn't have to supply counts the same as rain they did:
    it resets days_since_watered for the rule engine, the model and the UI, and
    it gives the ML flywheel the positive examples it otherwise never records
    in a rainy week. Caller commits.

    Idempotent — a bed/day that already has a WateringEvent is left alone, so
    re-running the nightly fetch (or a gap-fill that re-adds an old rain day)
    can't double-count, and a gardener's own logged amount always wins.
    """
    from apps.ml_service.app.watering_engine import rain_watering_amount

    from ..db.models import BedPlant, WateringEvent, WeatherLog

    cutoff = date.today() - timedelta(days=lookback_days)
    rain_days = [
        (lg.date, amount)
        for lg in db.query(WeatherLog).filter(WeatherLog.garden_id == garden.id,
                                              WeatherLog.date >= cutoff).all()
        if (amount := rain_watering_amount(lg.rainfall_in))
    ]
    bed_ids = [b.id for b in garden.beds]
    if not rain_days or not bed_ids:
        return 0

    already = {(ev.bed_id, ev.event_date) for ev in
               db.query(WateringEvent).filter(WateringEvent.garden_id == garden.id,
                                              WateringEvent.bed_id.in_(bed_ids),
                                              WateringEvent.event_date >= cutoff).all()}
    bps_by_bed: dict[int, list] = {}
    for bp in db.query(BedPlant).filter(BedPlant.bed_id.in_(bed_ids)).all():
        bps_by_bed.setdefault(bp.bed_id, []).append(bp)

    created = 0
    for rain_date, amount in sorted(rain_days):
        for bed_id, bps in bps_by_bed.items():   # empty beds have nothing to water
            if (bed_id, rain_date) not in already:
                db.add(WateringEvent(garden_id=garden.id, bed_id=bed_id,
                                     event_date=rain_date, amount=amount, source='rain'))
                already.add((bed_id, rain_date))
                created += 1
            # last_watered only ever moves forward — an older rain day must not
            # roll back a more recent watering.
            for bp in bps:
                if bp.last_watered is None or bp.last_watered < rain_date:
                    bp.last_watered = rain_date
                    bp.watering_amount = amount
                if bp.plant and (bp.plant.last_watered is None
                                 or bp.plant.last_watered < rain_date):
                    bp.plant.last_watered = rain_date
                    bp.plant.watering_amount = amount
    return created


def rainfall_summary(db: Session, garden_id: int, days: int = 7) -> dict:
    from ..db.models import WeatherLog
    cutoff = date.today() - timedelta(days=days)
    logs = (db.query(WeatherLog)
            .filter(WeatherLog.garden_id == garden_id, WeatherLog.date >= cutoff)
            .all())
    total = sum(l.rainfall_in or 0 for l in logs)
    return {'total_in': round(total, 2), 'days_with_data': len(logs)}


def ext_from_content_type(content_type: str) -> str:
    if 'png'  in content_type: return '.png'
    if 'webp' in content_type: return '.webp'
    return '.jpg'


# ── External API helpers ──────────────────────────────────────────────────────

def perenual_get(path: str, params: dict) -> tuple:
    """Return (data, err_type, err_msg)."""
    if not PERENUAL_KEY:
        return None, 'config', 'PERENUAL_API_KEY is not configured.'
    params['key'] = PERENUAL_KEY
    try:
        resp = http.get(f'https://perenual.com/api/{path}', params=params, timeout=8)
    except http.exceptions.Timeout:
        return None, 'network', 'Request to Perenual timed out.'
    except http.exceptions.RequestException as e:
        return None, 'network', f'Network error: {e}'
    if resp.status_code == 429:
        return None, 'rate_limit', (
            'Perenual daily limit reached (100 req/day on free plan). Try again tomorrow.'
        )
    if resp.status_code == 401:
        return None, 'auth', 'Invalid Perenual API key. Check your .env file.'
    if not resp.ok:
        return None, 'api', f'Perenual returned HTTP {resp.status_code}.'
    data = resp.json()
    if isinstance(data, dict) and 'Upgrade Plans' in str(data.get('message', '')):
        return None, 'rate_limit', 'This data requires a Perenual premium plan.'
    return data, None, None


def permapeople_post(path: str, body: dict) -> tuple:
    """Return (data, err_type, err_msg)."""
    if not PERMAPEOPLE_KEY_ID or not PERMAPEOPLE_KEY_SECRET:
        return None, 'config', 'Permapeople credentials not configured.'
    headers = {
        'x-permapeople-key-id':     PERMAPEOPLE_KEY_ID,
        'x-permapeople-key-secret': PERMAPEOPLE_KEY_SECRET,
        'Content-Type': 'application/json',
    }
    try:
        resp = http.post(f'https://permapeople.org/api/{path}', json=body, headers=headers, timeout=8)
    except http.exceptions.Timeout:
        return None, 'network', 'Request to Permapeople timed out.'
    except http.exceptions.RequestException as e:
        return None, 'network', f'Network error: {e}'
    if resp.status_code == 401:
        return None, 'auth', 'Invalid Permapeople credentials.'
    if not resp.ok:
        return None, 'api', f'Permapeople returned HTTP {resp.status_code}.'
    return resp.json(), None, None
