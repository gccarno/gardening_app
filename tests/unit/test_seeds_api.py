"""My seeds: the list, when to sow, adding to a garden, and packet photos."""
import io
from datetime import date

import pytest
from PIL import Image

from apps.backend.app.db.models import Garden, GardenMember, Plant, PlantLibrary, Seed, Task, User
from apps.backend.app.routers import seeds as seeds_router
from apps.backend.app.services import sowing


class _Day(date):
    """`date` with a chosen today."""
    now = date(2027, 1, 1)

    @classmethod
    def today(cls):
        return cls.now


@pytest.fixture(autouse=True)
def today(monkeypatch):
    monkeypatch.setattr(sowing, 'date', _Day)
    monkeypatch.setattr(seeds_router, 'date', _Day)
    _Day.now = date(2027, 1, 1)


@pytest.fixture
def files(monkeypatch):
    saved = {}
    monkeypatch.setattr(seeds_router, 'save_static', saved.__setitem__)
    monkeypatch.setattr(seeds_router, 'delete_static', lambda path: saved.pop(path, None))
    return saved


def _add(client, **fields):
    r = client.post('/api/seeds', json={'name': 'Tomato', **fields})
    assert r.status_code == 200, r.text
    return r.json()


def _sowing(client, garden, seed):
    listed = client.get(f'/api/seeds?garden_id={garden.id}').json()['seeds']
    return next(s for s in listed if s['id'] == seed['id'])['sowing']


@pytest.fixture
def stranger(db):
    u = User(email='other@example.com', password_hash='x')
    db.add(u)
    db.flush()
    return u


def test_add_edit_and_delete(client):
    seed = _add(client, variety=' Roma ', amount='some', packet_year=2025)
    assert (seed['variety'], seed['amount'], seed['packet_year']) == ('Roma', 'some', 2025)
    changed = client.put(f"/api/seeds/{seed['id']}", json={'name': 'Tomato', 'amount': 'low'}).json()
    assert (changed['variety'], changed['amount'], changed['packet_year']) == (None, 'low', None)
    client.delete(f"/api/seeds/{seed['id']}")
    assert client.get('/api/seeds').json()['seeds'] == []


@pytest.mark.parametrize('fields', [
    {'name': ''}, {'amount': 'lots'}, {'packet_year': 20}, {'sow_indoor_weeks': -3},
])
def test_rejects_bad_details(client, fields):
    assert client.post('/api/seeds', json={'name': 'Tomato', **fields}).status_code == 422


def test_rejects_blank_name_and_unknown_plant(client):
    assert client.post('/api/seeds', json={'name': '  '}).status_code == 400
    assert client.post('/api/seeds', json={'name': 'X', 'library_id': 999}).status_code == 404


def test_other_peoples_seeds_are_hidden(client, db, garden, stranger):
    seed = Seed(user_id=stranger.id, name='Secret', amount='plenty')
    db.add(seed)
    db.commit()
    assert client.get('/api/seeds').json()['seeds'] == []
    url = f'/api/seeds/{seed.id}'
    assert client.put(url, json={'name': 'Mine'}).status_code == 404
    assert client.delete(url).status_code == 404
    assert client.post(f'{url}/add-to-garden', json={'garden_id': garden.id}).status_code == 404
    assert client.delete(f'{url}/photo').status_code == 404


def test_needs_access_to_the_garden(client, db, user):
    theirs = Garden(name='Theirs')
    shared = Garden(name='Shared')
    db.add_all([theirs, shared])
    db.flush()
    db.add(GardenMember(garden_id=shared.id, user_id=user.id, role='viewer'))
    db.commit()
    seed = _add(client)
    assert client.get(f'/api/seeds?garden_id={theirs.id}').status_code == 404
    url = f"/api/seeds/{seed['id']}/add-to-garden"
    assert client.post(url, json={'garden_id': theirs.id}).status_code == 404
    assert client.post(url, json={'garden_id': shared.id}).status_code == 403


@pytest.mark.parametrize('now, expected', [
    # The garden's frost date is saved as 2026-04-15; sowing 6 weeks before, or 2 after.
    (date(2027, 1, 1), ('2027-03-04', 'indoors')),
    (date(2027, 4, 1), ('2027-03-04', 'indoors')),    # four weeks late is still fine
    (date(2027, 4, 2), ('2027-04-29', 'outdoors')),
    (date(2027, 5, 28), ('2028-03-04', 'indoors')),
])
def test_next_sowing_date(client, garden, library_plant, now, expected):
    seed = _add(client, library_id=library_plant.id)
    _Day.now = now
    sow = _sowing(client, garden, seed)
    assert (sow['date'], sow['where']) == expected


def test_dates_from_the_packet_replace_the_librarys(client, garden, library_plant):
    seed = _add(client, library_id=library_plant.id, direct_sow_offset=0)
    assert _sowing(client, garden, seed) == {'date': '2027-04-15', 'where': 'outdoors'}


def test_no_date_without_timing_or_frost(client, db, user, garden, library_plant):
    assert _sowing(client, garden, _add(client, name='Mystery')) is None
    tropical = Garden(name='Warm', usda_zone='11')
    db.add(tropical)
    db.flush()
    db.add(GardenMember(garden_id=tropical.id, user_id=user.id, role='owner'))
    db.commit()
    assert _sowing(client, tropical, _add(client, library_id=library_plant.id)) is None
    assert client.get(f'/api/seeds?garden_id={tropical.id}').json()['has_frost_date'] is False


def test_add_to_garden(client, db, garden, library_plant):
    seed = _add(client, library_id=library_plant.id, variety='Roma')
    r = client.post(f"/api/seeds/{seed['id']}/add-to-garden", json={'garden_id': garden.id}).json()
    plant, task = db.get(Plant, r['plant_id']), db.get(Task, r['task_id'])
    assert (plant.name, plant.status, plant.garden_id, plant.library_id) == (
        'Tomato (Roma)', 'planning', garden.id, library_plant.id)
    assert (task.title, task.task_type, task.plant_id, task.garden_id, task.due_date) == (
        'Sow Tomato (Roma) indoors', 'seeding', plant.id, garden.id, date(2027, 3, 4))


def test_add_to_garden_late_or_undated(client, db, garden, library_plant):
    _Day.now = date(2027, 3, 20)
    late = _add(client, library_id=library_plant.id)
    r = client.post(f"/api/seeds/{late['id']}/add-to-garden", json={'garden_id': garden.id}).json()
    assert r['due_date'] == '2027-03-20'
    r = client.post(f"/api/seeds/{_add(client, name='Mystery')['id']}/add-to-garden",
                    json={'garden_id': garden.id}).json()
    assert r['due_date'] is None
    assert db.get(Task, r['task_id']).title == 'Sow Mystery'


def _jpeg(size=(3000, 2000), **save):
    out = io.BytesIO()
    Image.new('RGB', size, 'green').save(out, format='JPEG', **save)
    return out.getvalue()


def _send(client, seed, data):
    return client.post(f"/api/seeds/{seed['id']}/photo", files={'image': ('p.jpg', data, 'image/jpeg')})


def test_photo_is_shrunk_turned_and_stripped(client, files):
    exif = Image.Exif()
    exif[0x0112] = 6                       # taken with the phone on its side
    exif.get_ifd(0x8825)[2] = (40.0, 1.0, 1.0)   # where
    seed = _add(client)
    photo = _send(client, seed, _jpeg(exif=exif)).json()['photo']
    img = Image.open(io.BytesIO(files[photo]))
    assert img.height > img.width and max(img.size) <= 1600
    assert not img.getexif()


def test_photo_replaced_removed_and_deleted_with_seed(client, files):
    seed = _add(client)
    first = _send(client, seed, _jpeg()).json()['photo']
    second = _send(client, seed, _jpeg()).json()['photo']
    assert first != second and list(files) == [second]
    # Editing the details leaves the photo alone.
    kept = client.put(f"/api/seeds/{seed['id']}", json={'name': 'Basil'}).json()
    assert kept['photo'] == second
    assert client.delete(f"/api/seeds/{seed['id']}/photo").json()['photo'] is None
    assert files == {}
    _send(client, seed, _jpeg())
    client.delete(f"/api/seeds/{seed['id']}")
    assert files == {}


def test_not_a_photo(client, files):
    assert _send(client, _add(client), b'hello').status_code == 400
    assert files == {}


def test_library_best_match_first(client, db):
    db.add_all([PlantLibrary(name=n, type=t) for n, t in
                [('Pear', 'fruit'), ('Chickpea', 'aaa'), ('Pea', 'vegetable'), ('Peanut', 'bbb')]])
    db.commit()
    names = [e['name'] for e in client.get('/api/library?q=pea&best_match=true').json()['entries']]
    assert names[0] == 'Pea' and names[-1] == 'Chickpea'


def test_library_can_list_only_the_plants_you_have_seeds_for(client, db, stranger):
    basil, leek, kale = (PlantLibrary(name=n) for n in ('Basil', 'Leek', 'Kale'))
    db.add_all([basil, leek, kale])
    db.commit()
    _add(client, name='Basil', library_id=basil.id)
    _add(client, name='Basil', library_id=basil.id, variety='Thai')
    _add(client, name='Leek', library_id=leek.id)
    _add(client, name='Mystery')
    db.add(Seed(user_id=stranger.id, name='Kale', library_id=kale.id))
    db.commit()

    def names(query=''):
        data = client.get(f'/api/library?my_seeds=true{query}').json()
        assert data['total'] == len(data['entries'])
        return [e['name'] for e in data['entries']]

    assert names() == ['Basil', 'Leek']
    assert names('&q=lee') == ['Leek']
