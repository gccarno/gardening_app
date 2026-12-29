"""
Task CRUD API routes (JSON — these replace the Flask form-POST/redirect handlers).
"""
from datetime import date
from datetime import date as Date
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel
from sqlalchemy import or_
from sqlalchemy.orm import Session

from ..db.models import Task, User
from ..db.session import get_db
from ..services.auth import (
    get_current_user, member_garden_ids, require_garden, require_resource,
)
from ..services.client_key import commit_new, find_or_new
from ..services.helpers import get_or_404

router = APIRouter(prefix='/api', tags=['tasks'])

_VALID_TYPES = {
    'seeding', 'transplanting', 'weeding', 'watering',
    'fertilizing', 'mulching', 'harvest', 'other',
}


@router.get('/tasks')
def list_tasks(
    completed: Optional[bool] = None,
    garden_id: Optional[int] = None,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    q = db.query(Task)
    if completed is not None:
        q = q.filter(Task.completed == completed)
    if garden_id is not None:
        require_garden(db, user, garden_id, 'viewer')
        q = q.filter(Task.garden_id == garden_id)
    else:
        member_ids = member_garden_ids(db, user)
        q = q.filter(or_(Task.garden_id.in_(member_ids), Task.garden_id.is_(None)))
    tasks = q.order_by(Task.completed.asc(), Task.due_date.asc().nullslast()).all()
    return [_serialize(t) for t in tasks]


@router.post('/tasks')
def create_task(body: dict,
                user: User = Depends(get_current_user),
                db: Session = Depends(get_db)):
    if not body.get('title'):
        raise HTTPException(status_code=400, detail='title required')
    if body.get('garden_id'):
        require_garden(db, user, int(body['garden_id']), 'editor')
    due = body.get('due_date')
    done = body.get('completed_date')
    task = find_or_new(db, user, Task, body.get('client_key'))
    task.title          = body['title']
    task.description    = body.get('description')
    task.due_date       = date.fromisoformat(due) if due else None
    task.task_type      = body.get('task_type') or 'other'
    task.plant_id       = body.get('plant_id') or None
    task.garden_id      = body.get('garden_id') or None
    task.bed_id         = body.get('bed_id') or None
    # Ticked off before it could be sent.
    task.completed      = bool(body.get('completed'))
    task.completed_date = date.fromisoformat(done) if done and task.completed else None
    commit_new(db, task)
    return _serialize(task)


@router.get('/tasks/{task_id}')
def get_task(task_id: int,
             user: User = Depends(get_current_user),
             db: Session = Depends(get_db)):
    return _serialize(require_resource(db, user, Task, task_id, 'viewer'))


@router.put('/tasks/{task_id}')
def update_task(task_id: int, body: dict,
                user: User = Depends(get_current_user),
                db: Session = Depends(get_db)):
    task = require_resource(db, user, Task, task_id, 'editor')
    due  = body.get('due_date')
    if 'title'       in body: task.title       = body['title']
    if 'description' in body: task.description = body.get('description')
    if 'due_date'    in body: task.due_date     = date.fromisoformat(due) if due else None
    if 'task_type'   in body: task.task_type    = body.get('task_type') or 'other'
    if 'plant_id'    in body: task.plant_id     = body.get('plant_id') or None
    if 'garden_id'   in body: task.garden_id    = body.get('garden_id') or None
    if 'bed_id'      in body: task.bed_id       = body.get('bed_id') or None
    db.commit()
    return _serialize(task)


class CompleteBody(BaseModel):
    completed: bool
    date: Optional[Date] = None


@router.post('/tasks/{task_id}/complete')
def toggle_complete(task_id: int, body: Optional[CompleteBody] = None,
                    user: User = Depends(get_current_user),
                    db: Session = Depends(get_db)):
    """Without a body this flips the task. With one it sets it, so an app that isn't sure
    its first try arrived can safely send it again."""
    task = require_resource(db, user, Task, task_id, 'editor')
    completed = not task.completed if body is None else body.completed
    if completed != task.completed:
        task.completed      = completed
        task.completed_date = (body and body.date or date.today()) if completed else None
    db.commit()
    return _serialize(task)


@router.delete('/tasks/{task_id}')
def delete_task(task_id: int,
                user: User = Depends(get_current_user),
                db: Session = Depends(get_db)):
    task = require_resource(db, user, Task, task_id, 'editor')
    db.delete(task)
    db.commit()
    return {'ok': True}


def _serialize(t: Task) -> dict:
    return {
        'id':             t.id,
        'title':          t.title,
        'description':    t.description,
        'due_date':       t.due_date.isoformat() if t.due_date else None,
        'task_type':      t.task_type,
        'completed':      t.completed,
        'completed_date': t.completed_date.isoformat() if t.completed_date else None,
        'plant_id':       t.plant_id,
        'garden_id':      t.garden_id,
        'bed_id':         t.bed_id,
        'plant_name':     t.plant.name if t.plant else None,
    }
