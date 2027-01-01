"""Garden CRUD + dashboard endpoint tests.

External ZIP/frost lookups are monkeypatched — tests must never hit the network.
"""
from datetime import date, timedelta

import pytest

from apps.backend.app.routers import gardens as gardens_router
from apps.backend.app.db.models import Garden, Plant, PlantLibrary, Task


@pytest.fixture(autouse=True)
def _no_network(monkeypatch):
    monkeypatch.setattr(gardens_router, '_apply_zip', lambda garden, zip_code: None)
    monkeypatch.setattr(gardens_router, '_apply_frost', lambda garden, zip_code: None)


def test_create_garden(client):
    r = client.post('/api/gardens', json={'name': 'Backyard'})
    assert r.status_code == 200
    data = r.json()
    assert data['name'] == 'Backyard'
    assert data['unit'] == 'ft'


def test_list_gardens(client, garden):
    r = client.get('/api/gardens')
    assert r.status_code == 200
    assert any(g['id'] == garden.id for g in r.json())


def test_get_garden_404(client):
    assert client.get('/api/gardens/99999').status_code == 404


def test_update_garden(client, garden):
    r = client.put(f'/api/gardens/{garden.id}', json={
        'name': 'Renamed', 'watering_frequency_days': 3,
        'last_frost_date': '2026-04-20',
    })
    assert r.status_code == 200
    data = r.json()
    assert data['name'] == 'Renamed'
    assert data['watering_frequency_days'] == 3
    assert data['last_frost_date'] == '2026-04-20'


def test_update_same_zip_regeocodes_when_coordinates_missing(client, db, garden, monkeypatch):
    """Re-saving the same ZIP must retry the lookup if it left no coordinates,
    otherwise the phone's "add a ZIP code" box can never fix the garden."""
    calls = []
    monkeypatch.setattr(gardens_router, '_apply_zip',
                        lambda g, z: calls.append(z) or setattr(g, 'latitude', 39.77))
    garden.zip_code, garden.latitude = '19350', None
    db.commit()

    client.put(f'/api/gardens/{garden.id}', json={'zip_code': '19350'})
    assert calls == ['19350']

    client.put(f'/api/gardens/{garden.id}', json={'zip_code': '19350'})
    assert calls == ['19350']  # coordinates now set: no second lookup


def test_delete_garden(client, garden):
    assert client.delete(f'/api/gardens/{garden.id}').json()['ok'] is True
    assert client.get(f'/api/gardens/{garden.id}').status_code == 404


def test_delete_garden_clears_watering_rows(client, db, garden, bed):
    """A watered garden must still delete.

    Only WeatherLog was cleared here; watering_event and ml_watering_snapshot
    have the same NOT NULL garden_id with no cascade, so they raised a
    ForeignKeyViolation 500 on Postgres. SQLite does not enforce FKs here, so
    assert the rows are gone rather than relying on the IntegrityError.
    """
    from datetime import date

    from apps.backend.app.db.models import MlWateringSnapshot, WateringEvent

    db.add(WateringEvent(garden_id=garden.id, bed_id=bed.id,
                         event_date=date.today(), amount='light', source='user'))
    db.add(MlWateringSnapshot(garden_id=garden.id, bed_id=bed.id,
                              snapshot_date=date.today()))
    db.flush()

    assert client.delete(f'/api/gardens/{garden.id}').json()['ok'] is True
    assert db.query(WateringEvent).filter_by(garden_id=garden.id).count() == 0
    assert db.query(MlWateringSnapshot).filter_by(garden_id=garden.id).count() == 0


def test_default_garden_setting(client, garden):
    assert client.get('/api/settings/default-garden').json()['garden_id'] is None
    client.post('/api/settings/default-garden', json={'garden_id': garden.id})
    assert client.get('/api/settings/default-garden').json()['garden_id'] == garden.id
    # E2E teardown restores a "no default" state through this same path.
    client.post('/api/settings/default-garden', json={'garden_id': None})
    assert client.get('/api/settings/default-garden').json()['garden_id'] is None


def test_default_garden_setting_ignores_unreachable_garden(client, garden):
    """A default pointing at a garden the caller can't reach reads back as None.

    The setting is global and was returned unvalidated, so after an E2E run left
    it on a since-deleted garden the mobile dashboard — which does
    `defaultId ?: gardens.first()` — sent every request to a 404 instead of
    falling back to a garden the user actually has.
    """
    client.post('/api/settings/default-garden', json={'garden_id': garden.id})
    client.delete(f'/api/gardens/{garden.id}')
    assert client.get('/api/settings/default-garden').json()['garden_id'] is None


# ── Dashboard ─────────────────────────────────────────────────────────────────

def test_dashboard_metrics(client, db, garden, bed):
    db.add(Plant(name='Tomato', garden_id=garden.id, status='growing'))
    db.add(Plant(name='Basil', garden_id=garden.id, status='planning'))
    db.add(Task(title='Overdue', garden_id=garden.id, completed=False,
                due_date=date.today() - timedelta(days=2)))
    db.add(Task(title='Soon', garden_id=garden.id, completed=False,
                due_date=date.today() + timedelta(days=2)))
    db.flush()

    r = client.get(f'/api/dashboard?garden_id={garden.id}')
    assert r.status_code == 200
    m = r.json()['metrics']
    assert m['bed_count'] == 1
    assert m['plant_count'] == 2
    # Regression: used to count status == 'active' which never matches
    assert m['plants_active'] == 1
    assert m['task_count'] == 2
    assert m['overdue_tasks'] == 1


def test_dashboard_upcoming_and_hint(client, garden, upcoming_task):
    r = client.get(f'/api/dashboard?garden_id={garden.id}')
    data = r.json()
    assert data['upcoming_tasks'][0]['title'] == 'Water tomatoes'
    assert data['season'] in ('Winter', 'Spring', 'Summer', 'Fall')
    assert data['hint_action']


def test_quick_task_autotitle(client, garden):
    r = client.post(f'/api/gardens/{garden.id}/quick-task', json={'task_type': 'weeding'})
    assert r.status_code == 200
    task_id = r.json()['task_id']
    t = client.get(f'/api/tasks/{task_id}').json()
    assert t['title'] == f'Weed {garden.name}'


@pytest.mark.parametrize('task_type, dates, weeks', [
    ('seeding', dict(sow_indoor_weeks=6, direct_sow_offset=2), -6),
    ('seeding', dict(direct_sow_offset=-4), -4),
    ('seeding', dict(direct_sow_offset=0), 0),
    ('seeding', dict(transplant_offset=2), None),
    ('transplanting', dict(transplant_offset=0), 0),
    ('transplanting', dict(transplant_offset=2), 2),
])
def test_quick_task_due_date_from_sowing_dates(client, db, garden, task_type, dates, weeks):
    frost = (date.today() + timedelta(weeks=10)).replace(day=15)
    garden.last_frost_date = frost.replace(year=frost.year - 2)  # saved two years ago
    entry = PlantLibrary(name='Test crop', **dates)
    db.add(entry)
    db.flush()
    plant = Plant(name='Test crop', garden_id=garden.id, library_id=entry.id)
    db.add(plant)
    db.commit()
    r = client.post(f'/api/gardens/{garden.id}/quick-task',
                    json={'task_type': task_type, 'plant_id': plant.id})
    due = None if weeks is None else (frost + timedelta(weeks=weeks)).isoformat()
    assert client.get(f"/api/tasks/{r.json()['task_id']}").json()['due_date'] == due


def test_bulk_care_water(client, db, garden, plant_in_bed):
    r = client.post(f'/api/gardens/{garden.id}/bulk-care', json={'action': 'water'})
    assert r.status_code == 200
    assert r.json()['updated'] == 1
    db.expire_all()
    assert plant_in_bed.last_watered == date.today()
    assert plant_in_bed.bed_plants[0].last_watered == date.today()


def test_bulk_care_invalid_action(client, garden):
    r = client.post(f'/api/gardens/{garden.id}/bulk-care', json={'action': 'burn'})
    assert r.status_code == 400


def test_annotations_roundtrip(client, garden):
    shapes = [{'type': 'rect', 'x': 1, 'y': 2}]
    client.post(f'/api/gardens/{garden.id}/annotations', json={'shapes': shapes})
    assert client.get(f'/api/gardens/{garden.id}/annotations').json()['shapes'] == shapes


def _fake_zip(garden, zip_code):
    garden.city, garden.usda_zone = 'New York', '7b'
    garden.latitude, garden.longitude = 40.7, -74.0


def test_create_answers_before_the_zip_lookup(client, db, monkeypatch):
    monkeypatch.setattr(gardens_router, '_apply_zip', _fake_zip)
    created = client.post('/api/gardens', json={'name': 'G', 'zip_code': '10001'}).json()
    assert created['zip_code'] == '10001'
    assert created['latitude'] is None

    db.expire_all()
    saved = client.get(f"/api/gardens/{created['id']}").json()
    assert (saved['city'], saved['usda_zone'], saved['latitude']) == ('New York', '7b', 40.7)


def test_new_zip_drops_the_old_location(client, db, garden):
    """If the lookup finds nothing, the old city must not sit beside the new ZIP."""
    garden.zip_code, garden.city, garden.usda_zone, garden.latitude = '90210', 'Beverly Hills', '10b', 34.1
    db.commit()
    client.put(f'/api/gardens/{garden.id}', json={'zip_code': '10001'})
    db.expire_all()
    saved = client.get(f'/api/gardens/{garden.id}').json()
    assert saved['zip_code'] == '10001'
    assert saved['city'] is None and saved['usda_zone'] is None and saved['latitude'] is None


def test_unchanged_zip_is_not_looked_up_again(client, db, garden, monkeypatch):
    calls = []
    monkeypatch.setattr(gardens_router, '_apply_zip', lambda g, z: calls.append(z))
    garden.zip_code, garden.latitude = '10001', 40.7
    db.commit()
    client.put(f'/api/gardens/{garden.id}', json={'name': 'X', 'zip_code': '10001'})
    assert calls == []


def test_late_lookup_does_not_overwrite_a_newer_zip(db, engine, garden, monkeypatch):
    garden.zip_code = '94110'
    db.commit()
    monkeypatch.setattr(gardens_router, '_apply_zip', _fake_zip)
    gardens_router._finish_zip_lookup(engine, garden.id, '10001')
    db.expire_all()
    assert garden.zip_code == '94110'
    assert garden.city == 'Chicago'


def test_delete_garden_removes_everything_in_it(client, db, garden, plant_in_bed, upcoming_task):
    """Rows left without a garden are visible to every logged-in user."""
    from sqlalchemy import text

    from apps.backend.app.db.models import (
        BedPlant, CanvasPlant, CompostBin, GardenBed, JournalEntry, PlantLibrary,
        PlantObservation, SeedTray,
    )
    other = Garden(name='Kept')
    db.add(other)
    db.flush()
    bp = plant_in_bed.bed_plants[0]
    kept_task = Task(title='Kept', garden_id=other.id, plant_id=plant_in_bed.id, bed_id=bp.bed_id)
    db.add_all([
        kept_task,
        Plant(name='Kept', garden_id=other.id),
        JournalEntry(garden_id=garden.id, plant_id=plant_in_bed.id, title='J', entry_date=date.today()),
        SeedTray(garden_id=garden.id, plant_name='S', slot_number=1, sow_date=date.today()),
        CompostBin(garden_id=garden.id, name='C', started_date=date.today()),
        CanvasPlant(garden_id=garden.id, plant_id=plant_in_bed.id, pos_x=1, pos_y=1),
        PlantObservation(bed_plant_id=bp.id, observation_date=date.today(), observation_type='healthy'),
    ])
    db.commit()
    db.execute(text('PRAGMA foreign_keys=ON'))  # as Postgres does

    assert client.delete(f'/api/gardens/{garden.id}').status_code == 200

    db.expire_all()
    for model in (GardenBed, BedPlant, PlantObservation, JournalEntry, SeedTray, CompostBin, CanvasPlant):
        assert db.query(model).count() == 0, model.__name__
    assert [p.name for p in db.query(Plant)] == ['Kept']
    assert [t.title for t in db.query(Task)] == ['Kept']
    assert kept_task.plant_id is None and kept_task.bed_id is None
    assert db.query(PlantLibrary).count() == 1
