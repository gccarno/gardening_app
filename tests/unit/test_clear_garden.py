"""Clearing a garden at the end of the season."""
from datetime import date

from apps.backend.app.db.models import (
    BedPlant, CanvasPlant, Garden, GardenBed, GardenMember, JournalEntry, Plant, PlantLibrary, Task,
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


def test_plants_named_to_keep_stay_as_they_are(client, db, garden, bed, plant_in_bed):
    berry, mint = _add(db, Plant(name='Strawberry', garden_id=garden.id, status='growing'),
                       Plant(name='Pot Mint', garden_id=garden.id, status='growing'))
    _add(db, BedPlant(bed_id=bed.id, plant_id=berry.id),
         Task(title='Net it', plant_id=berry.id, garden_id=garden.id),
         CanvasPlant(garden_id=garden.id, label='Old Oak'), CanvasPlant(garden_id=garden.id, label='Bean Row'))

    r = client.post(f'/api/gardens/{garden.id}/clear', json={'keep': ['Strawberry', 'Pot Mint', 'Old Oak']})

    assert r.json()['cleared'] == 1
    assert [bp.plant_id for bp in db.query(BedPlant)] == [berry.id]
    assert [cp.label for cp in db.query(CanvasPlant)] == ['Old Oak']
    assert (berry.status, mint.status, plant_in_bed.status) == ('growing', 'growing', 'harvested')
    assert db.query(Task).count() == 1


def test_preview_counts_by_name_and_suggests_perennials(client, db, garden, bed, plant_in_bed):
    tree = PlantLibrary(name='Hazel', type='tree')
    a, b, cherry, _ = _add(db, Plant(name='Everbearing Strawberry'), Plant(name='Everbearing Strawberry'),
                           Plant(name='Cherry Tomato'), tree)
    _add(db, BedPlant(bed_id=bed.id, plant_id=a.id), BedPlant(bed_id=bed.id, plant_id=b.id),
         BedPlant(bed_id=bed.id, plant_id=cherry.id), CanvasPlant(garden_id=garden.id, plant_id=a.id),
         CanvasPlant(garden_id=garden.id, library_id=tree.id), Plant(name='Next Year Pea', garden_id=garden.id))
    plants = client.get(f'/api/gardens/{garden.id}/clear').json()['plants']
    assert [(p['name'], p['count'], p['perennial']) for p in plants] == [
        ('Everbearing Strawberry', 2, True), ('Hazel', 1, True),
        ('Cherry Tomato', 1, False), (plant_in_bed.name, 1, False)]
