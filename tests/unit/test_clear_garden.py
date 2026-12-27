"""Clearing a garden at the end of the season."""
from datetime import date

from apps.backend.app.db.models import (
    BedPlant, CanvasPlant, Garden, GardenBed, GardenMember, JournalEntry, Plant, Task,
)


def _add(db, *rows):
    db.add_all(rows)
    db.commit()
    return rows


def test_empties_beds_and_map_but_keeps_the_plants_on_record(client, db, garden, bed, plant_in_bed):
    from_map, on_canvas, loose, planned = _add(
        db, Plant(name='Basil'), Plant(name='Rose', garden_id=garden.id),
        Plant(name='Pot Mint', garden_id=garden.id, status='growing'),
        Plant(name='Next Year Pea', garden_id=garden.id))
    _add(db, BedPlant(bed_id=bed.id, plant_id=from_map.id),
         CanvasPlant(garden_id=garden.id, plant_id=on_canvas.id),
         JournalEntry(garden_id=garden.id, plant_id=from_map.id, title='Good year',
                      entry_date=date.today()))

    r = client.post(f'/api/gardens/{garden.id}/clear')

    assert r.json() == {'ok': True, 'cleared': 4}
    assert db.query(BedPlant).count() == db.query(CanvasPlant).count() == 0
    assert db.query(GardenBed).count() == db.query(JournalEntry).count() == 1
    for plant in (plant_in_bed, from_map, on_canvas, loose):
        # A plant with no garden would be visible to every logged-in user
        assert (plant.status, plant.garden_id) == ('harvested', garden.id)
    assert planned.status == 'planning'


def test_removes_only_the_cleared_plants_unfinished_tasks(client, db, garden, bed, plant_in_bed):
    _add(db, Task(title='Water it', plant_id=plant_in_bed.id, garden_id=garden.id),
         Task(title='Picked', plant_id=plant_in_bed.id, garden_id=garden.id, completed=True),
         Task(title='Mulch bed', bed_id=bed.id, garden_id=garden.id))
    client.post(f'/api/gardens/{garden.id}/clear')
    assert {t.title for t in db.query(Task)} == {'Picked', 'Mulch bed'}


def test_leaves_other_gardens_alone(client, db, user, garden, bed, plant_in_bed):
    other, = _add(db, Garden(name='Other'))
    other_bed, _ = _add(db, GardenBed(name='B', garden_id=other.id),
                        GardenMember(garden_id=other.id, user_id=user.id, role='owner'))
    shared, theirs = _add(db, Plant(name='Shared'), Plant(name='Theirs', garden_id=other.id, status='growing'))
    _add(db, BedPlant(bed_id=bed.id, plant_id=shared.id), BedPlant(bed_id=other_bed.id, plant_id=shared.id),
         BedPlant(bed_id=other_bed.id, plant_id=theirs.id))

    client.post(f'/api/gardens/{garden.id}/clear')

    assert {bp.bed_id for bp in db.query(BedPlant)} == {other_bed.id}
    assert (shared.status, theirs.status) == ('planning', 'growing')


def test_only_the_owner_can_clear(client, db, user):
    g, = _add(db, Garden(name="Friend's"))
    _add(db, GardenMember(garden_id=g.id, user_id=user.id, role='editor'))
    assert client.post(f'/api/gardens/{g.id}/clear').status_code == 403
