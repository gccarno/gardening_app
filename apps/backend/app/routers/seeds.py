"""
My seeds: the packets a person has, when to sow them, and adding them to a garden.
Seeds belong to a person rather than a garden, so one packet can be used in any garden.
"""
import io
import uuid
from datetime import date
from typing import Literal, Optional

from fastapi import APIRouter, Depends, File, HTTPException, UploadFile
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session, joinedload

from ..db.models import Garden, Plant, PlantLibrary, Seed, Task, User
from ..db.session import get_db
from ..services.auth import get_current_user, require_garden
from ..services.helpers import get_or_404
from ..services.sowing import last_frost, next_sowing
from ..services.storage import delete_static, save_static

router = APIRouter(prefix='/api', tags=['seeds'])

_MAX_PHOTO_BYTES = 15 * 1024 * 1024
_MAX_PHOTO_DIM = 1600


class SeedBody(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    library_id: Optional[int] = None
    variety: Optional[str] = Field(default=None, max_length=100)
    amount: Literal['plenty', 'some', 'low'] = 'plenty'
    packet_year: Optional[int] = Field(default=None, ge=1950, le=2100)
    notes: Optional[str] = None
    # From the packet. Used instead of the plant library's.
    sow_indoor_weeks: Optional[int] = Field(default=None, ge=0, le=26)
    direct_sow_offset: Optional[int] = Field(default=None, ge=-26, le=26)


class AddToGarden(BaseModel):
    garden_id: int


def _sowing(seed: Seed, garden: Garden) -> Optional[dict]:
    own = (seed.sow_indoor_weeks, seed.direct_sow_offset)
    lib = seed.library_entry
    if own == (None, None) and lib:
        own = (lib.sow_indoor_weeks, lib.direct_sow_offset)
    return next_sowing(last_frost(garden), *own)


def _serialize(seed: Seed, garden: Optional[Garden] = None) -> dict:
    lib = seed.library_entry
    return {
        'id':                seed.id,
        'name':              seed.name,
        'library_id':        seed.library_id,
        'variety':           seed.variety,
        'amount':            seed.amount,
        'packet_year':       seed.packet_year,
        'notes':             seed.notes,
        'sow_indoor_weeks':  seed.sow_indoor_weeks,
        'direct_sow_offset': seed.direct_sow_offset,
        'photo':             seed.photo,
        'image_filename':    seed.photo or (lib.image_filename if lib else None),
        'sowing':            _sowing(seed, garden) if garden else None,
    }


def _own_seed(db: Session, user: User, seed_id: int) -> Seed:
    seed = db.get(Seed, seed_id)
    if seed is None or seed.user_id != user.id:
        raise HTTPException(status_code=404, detail=f'Seed {seed_id} not found')
    return seed


def _save(db: Session, seed: Seed, body: SeedBody) -> dict:
    if body.library_id is not None:
        get_or_404(db, PlantLibrary, body.library_id)
    if not body.name.strip():
        raise HTTPException(status_code=400, detail='name required')
    for field, value in body.model_dump().items():
        setattr(seed, field, (value.strip() or None) if isinstance(value, str) else value)
    db.add(seed)
    db.commit()
    return _serialize(seed)


@router.get('/seeds')
def api_seeds_list(garden_id: Optional[int] = None,
                   user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """The person's seeds. With a garden, also when to sow each one there."""
    garden = require_garden(db, user, garden_id, 'viewer') if garden_id else None
    frost = last_frost(garden) if garden else None
    seeds = (db.query(Seed).options(joinedload(Seed.library_entry))
             .filter(Seed.user_id == user.id).order_by(Seed.name, Seed.variety, Seed.id))
    return {
        'has_frost_date': frost is not None,
        'seeds': [_serialize(s, garden) for s in seeds],
    }


@router.post('/seeds')
def api_seed_create(body: SeedBody, user: User = Depends(get_current_user),
                    db: Session = Depends(get_db)):
    return _save(db, Seed(user_id=user.id), body)


@router.put('/seeds/{seed_id}')
def api_seed_update(seed_id: int, body: SeedBody, user: User = Depends(get_current_user),
                    db: Session = Depends(get_db)):
    return _save(db, _own_seed(db, user, seed_id), body)


@router.delete('/seeds/{seed_id}')
def api_seed_delete(seed_id: int, user: User = Depends(get_current_user),
                    db: Session = Depends(get_db)):
    seed = _own_seed(db, user, seed_id)
    photo = seed.photo
    db.delete(seed)
    db.commit()
    if photo:
        delete_static(photo)
    return {'ok': True}


@router.post('/seeds/{seed_id}/add-to-garden')
def api_seed_add_to_garden(seed_id: int, body: AddToGarden,
                           user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """Adds the plant to the garden's plans, with a task for sowing it."""
    seed = _own_seed(db, user, seed_id)
    garden = require_garden(db, user, body.garden_id, 'editor')
    name = f'{seed.name} ({seed.variety})' if seed.variety else seed.name
    sowing = _sowing(seed, garden)
    plant = Plant(name=name[:100], type=seed.library_entry.type if seed.library_entry else None,
                  library_id=seed.library_id, garden_id=garden.id, status='planning')
    db.add(plant)
    db.flush()
    task = Task(title=f'Sow {plant.name} {sowing["where"]}' if sowing else f'Sow {plant.name}',
                task_type='seeding', garden_id=garden.id, plant_id=plant.id,
                due_date=max(date.fromisoformat(sowing['date']), date.today()) if sowing else None)
    db.add(task)
    db.commit()
    return {'plant_id': plant.id, 'plant_name': plant.name, 'task_id': task.id,
            'due_date': task.due_date.isoformat() if task.due_date else None}


# ── Packet photo ──────────────────────────────────────────────────────────────

def _prepare_photo(raw: bytes) -> bytes:
    """Smaller, the right way up, and without the details a phone adds, such as where
    it was taken."""
    from PIL import Image, ImageOps
    img = Image.open(io.BytesIO(raw))
    img.draft('RGB', (_MAX_PHOTO_DIM, _MAX_PHOTO_DIM))
    img = ImageOps.exif_transpose(img).convert('RGB')
    img.thumbnail((_MAX_PHOTO_DIM, _MAX_PHOTO_DIM))
    out = io.BytesIO()
    img.save(out, format='JPEG', quality=85)
    return out.getvalue()


@router.post('/seeds/{seed_id}/photo')
def api_seed_photo(seed_id: int, image: UploadFile = File(...),
                   user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    seed = _own_seed(db, user, seed_id)
    raw = image.file.read(_MAX_PHOTO_BYTES + 1)
    if len(raw) > _MAX_PHOTO_BYTES:
        raise HTTPException(status_code=400, detail='Photo too large (max 15 MB)')
    try:
        data = _prepare_photo(raw)
    except Exception:
        raise HTTPException(status_code=400, detail='Could not read that photo') from None
    # A new name every time: the old one is cached for good.
    old, seed.photo = seed.photo, f'seed_photos/{uuid.uuid4().hex}.jpg'
    save_static(seed.photo, data)
    db.commit()
    if old:
        delete_static(old)
    return _serialize(seed)


@router.delete('/seeds/{seed_id}/photo')
def api_seed_photo_remove(seed_id: int, user: User = Depends(get_current_user),
                          db: Session = Depends(get_db)):
    seed = _own_seed(db, user, seed_id)
    old, seed.photo = seed.photo, None
    db.commit()
    if old:
        delete_static(old)
    return _serialize(seed)
