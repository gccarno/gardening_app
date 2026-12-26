"""Watering a whole bed in one tap."""
from datetime import date, timedelta

from apps.backend.app.db.models import BedPlant, Garden, GardenBed, GardenMember, Plant, WateringEvent

TODAY = date.today()


def _water(client, bed, day=TODAY):
    return client.post(f'/api/beds/{bed.id}/water', json={'date': day.isoformat()})


def test_waters_every_plant_and_logs_the_bed_once(client, db, garden, bed, plant_in_bed):
    other = Plant(name='Basil', garden_id=garden.id)
    db.add(other)
    db.flush()
    db.add(BedPlant(bed_id=bed.id, plant_id=other.id, last_watered=TODAY - timedelta(days=9)))
    db.commit()
    db.refresh(bed)

    assert _water(client, bed).status_code == 200
    assert _water(client, bed).status_code == 200   # a second tap changes nothing

    assert [bp.last_watered for bp in bed.bed_plants] == [TODAY, TODAY]
    assert plant_in_bed.last_watered == other.last_watered == TODAY
    events = db.query(WateringEvent).all()
    assert [(e.bed_id, e.garden_id, e.source) for e in events] == [(bed.id, garden.id, 'user')]


def test_grid_reports_when_the_bed_was_last_watered(client, bed, plant_in_bed):
    url = f'/api/beds/{bed.id}/grid'
    assert client.get(url).json()['bed']['last_watered'] is None
    _water(client, bed)
    assert client.get(url).json()['bed']['last_watered'] == TODAY.isoformat()


def test_rejects_an_empty_bed_and_bad_dates(client, bed):
    assert _water(client, bed).status_code == 400
    assert _water(client, bed, TODAY + timedelta(days=2)).status_code == 400
    assert client.post(f'/api/beds/{bed.id}/water', json={'date': 'today'}).status_code == 400


def test_a_viewer_cannot_water(client, db, user):
    g = Garden(name="Friend's")
    db.add(g)
    db.flush()
    b = GardenBed(name='B', garden_id=g.id)
    db.add_all([b, GardenMember(garden_id=g.id, user_id=user.id, role='viewer')])
    db.commit()
    assert _water(client, b).status_code == 403
