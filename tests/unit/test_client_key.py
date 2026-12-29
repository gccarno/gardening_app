"""New tasks and notes sent more than once are added once."""
import pytest
from fastapi import HTTPException
from sqlalchemy.exc import IntegrityError

from apps.backend.app.db.models import Garden, JournalEntry, Task
from apps.backend.app.services.client_key import commit_new

KEY = '7d0c1c1e-3c1b-4f6e-9c39-6a2f0f6f1a11'


def test_task_sent_again_updates_the_first(client, db, garden):
    body = {'client_key': KEY, 'title': 'Weed', 'garden_id': garden.id, 'due_date': '2026-07-10'}
    first = client.post('/api/tasks', json=body).json()
    again = client.post('/api/tasks', json={
        **body, 'title': 'Weed beds', 'completed': True, 'completed_date': '2026-07-09'}).json()
    assert again['id'] == first['id']
    assert (again['title'], again['completed'], again['completed_date']) == ('Weed beds', True, '2026-07-09')
    assert db.query(Task).count() == 1


def test_without_a_key_every_task_is_new(client, db, garden):
    for _ in range(2):
        client.post('/api/tasks', json={'title': 'Weed', 'garden_id': garden.id})
    assert db.query(Task).count() == 2


def test_note_sent_again_is_added_once(client, db, garden):
    body = {'client_key': KEY, 'title': 'First tomato', 'body': 'Red!', 'entry_date': '2026-07-10', 'tags': ['harvest']}
    ids = {client.post(f'/api/gardens/{garden.id}/journal', json=body).json()['id'] for _ in range(2)}
    assert len(ids) == 1
    entry = db.query(JournalEntry).one()
    assert (entry.title, entry.entry_date.isoformat()) == ('First tomato', '2026-07-10')


def test_a_key_does_not_open_someone_elses_task(client, db, garden):
    other = Garden(name='Not mine')
    db.add(other)
    db.flush()
    db.add(Task(title='Private', garden_id=other.id, client_key=KEY))
    db.commit()
    r = client.post('/api/tasks', json={'client_key': KEY, 'title': 'Mine now', 'garden_id': garden.id})
    assert r.status_code == 404
    assert db.query(Task).one().title == 'Private'


def test_two_at_once_asks_the_app_to_try_again(db, garden):
    db.add(Task(title='Weed', client_key=KEY))
    db.commit()
    with pytest.raises(HTTPException) as e:
        commit_new(db, Task(title='Weed', client_key=KEY))
    assert e.value.status_code == 503
    with pytest.raises(IntegrityError):   # anything else is still an error
        commit_new(db, Task(title=None))
