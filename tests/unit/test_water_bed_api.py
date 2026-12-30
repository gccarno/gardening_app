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


def test_undo_restores_each_plants_own_dates_and_the_history(client, db, garden, bed, plant_in_bed):
    earlier = TODAY - timedelta(days=9)
    other = Plant(name='Basil', garden_id=garden.id, last_watered=earlier)
    db.add(other)
    db.flush()
    db.add(BedPlant(bed_id=bed.id, plant_id=other.id, last_watered=earlier))
    db.add(WateringEvent(garden_id=garden.id, bed_id=bed.id, event_date=earlier, source='user'))
    db.commit()
    db.refresh(bed)

    undo = _water(client, bed).json()['undo']
    assert _water(client, bed).json()['undo'] is None   # nothing left to reverse
    assert client.post(f'/api/beds/{bed.id}/water/undo', json=undo).status_code == 200

    assert {bp.plant.name: bp.last_watered for bp in bed.bed_plants} == {'Tomato': None, 'Basil': earlier}
    assert (plant_in_bed.last_watered, other.last_watered) == (None, earlier)
    assert [e.event_date for e in db.query(WateringEvent)] == [earlier]


def test_undo_keeps_a_date_changed_since(client, db, bed, plant_in_bed):
    undo = _water(client, bed).json()['undo']
    bp = bed.bed_plants[0]
    bp.last_watered = TODAY - timedelta(days=1)
    db.commit()
    client.post(f'/api/beds/{bed.id}/water/undo', json=undo)
    assert bp.last_watered == TODAY - timedelta(days=1)


def test_undo_cannot_touch_another_bed(client, db, garden, bed, plant_in_bed):
    other = GardenBed(name='Other', garden_id=garden.id)
    db.add(other)
    db.commit()
    undo = _water(client, bed).json()['undo']
    assert client.post(f'/api/beds/{other.id}/water/undo', json=undo).status_code == 200
    assert bed.bed_plants[0].last_watered == TODAY
    assert db.query(WateringEvent).count() == 1


def test_a_watered_bed_no_longer_needs_water(client, bed, plant_in_bed, monkeypatch):
    from apps.ml_service.app import watering_engine
    monkeypatch.setattr(watering_engine, 'fetch_forecast_window', lambda *_: (None, None))
    url = f'/api/gardens/{bed.garden_id}/watering-status'
    assert client.get(url).json()['beds'][0]['label'] in ('water_today', 'urgent')
    _water(client, bed)
    assert client.get(url).json()['beds'][0]['label'] == 'ok'


def test_a_late_watering_is_logged_on_its_own_day_and_keeps_newer_dates(client, db, bed, plant_in_bed):
    monday = TODAY - timedelta(days=3)
    _water(client, bed)
    # Sent twice: the first reply never reached the phone.
    assert _water(client, bed, monday).json()['undo'] is not None
    assert _water(client, bed, monday).json()['undo'] is None

    assert bed.bed_plants[0].last_watered == plant_in_bed.last_watered == TODAY
    assert sorted(e.event_date for e in db.query(WateringEvent)) == [monday, TODAY]


def test_undoing_a_late_watering_leaves_the_newer_one(client, db, bed, plant_in_bed):
    _water(client, bed)
    undo = _water(client, bed, TODAY - timedelta(days=3)).json()['undo']
    client.post(f'/api/beds/{bed.id}/water/undo', json=undo)
    assert bed.bed_plants[0].last_watered == TODAY
    assert [e.event_date for e in db.query(WateringEvent)] == [TODAY]


def test_every_kind_of_watering_is_logged_on_the_date_given(client, db, garden, bed, plant_in_bed):
    """The server's clock is UTC, so its own date is wrong for part of the day."""
    day = TODAY - timedelta(days=1)
    care = {'last_watered': day.isoformat()}
    bp, plant = bed.bed_plants[0].id, plant_in_bed.id
    for url, body in [
        (f'/api/beds/{bed.id}/water', {'date': day.isoformat()}),
        (f'/api/bedplants/{bp}/care', care),
        ('/api/bedplants/bulk-care', {'ids': [bp], **care}),
        (f'/api/plants/{plant}/care', care),
        ('/api/plants/bulk-care', {'ids': [plant], **care}),
        ('/api/plants/sync', {'changes': [
            {'plant_id': plant, 'field': 'last_watered', 'proposed_value': day.isoformat()}]}),
        (f'/api/gardens/{garden.id}/bulk-care', {'action': 'water', 'date': day.isoformat()}),
    ]:
        db.query(WateringEvent).delete()
        assert client.post(url, json=body).status_code == 200, url
        assert [e.event_date for e in db.query(WateringEvent)] == [day], url


def _care(client, bp, **fields):
    assert client.post(f'/api/bedplants/{bp.id}/care', json=fields).status_code == 200


def test_care_sent_twice_logs_one_watering(client, db, plant_in_bed):
    bp = db.query(BedPlant).one()
    for _ in range(2):
        _care(client, bp, last_watered='2026-06-01', last_watered_seen=None)
    assert db.query(WateringEvent).count() == 1


def test_late_care_keeps_a_newer_watering_it_had_not_seen(client, db, plant_in_bed):
    bp = db.query(BedPlant).one()
    bp.last_watered = date(2026, 6, 5)
    db.commit()
    for late in ('2026-06-03', None):
        _care(client, bp, last_watered=late, last_watered_seen='2026-06-01', health_notes='Aphids')
        db.refresh(bp)
        assert (bp.last_watered, bp.health_notes) == (date(2026, 6, 5), 'Aphids')
    # Seen and corrected on purpose.
    _care(client, bp, last_watered='2026-06-03', last_watered_seen='2026-06-05')
    db.refresh(bp)
    assert bp.last_watered == date(2026, 6, 3)


def test_grid_carries_each_plants_care_details(client, db, plant_in_bed):
    bp = db.query(BedPlant).one()
    bp.grid_x = bp.grid_y = 0
    bp.health_notes = 'Aphids'
    db.commit()
    placed = client.get(f'/api/beds/{bp.bed_id}/grid').json()['placed']
    assert placed[0]['care'] == client.get(f'/api/bedplants/{bp.id}').json()
    assert placed[0]['care']['health_notes'] == 'Aphids'
