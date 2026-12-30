"""Adding something once, however often the app sends it.

Without a reply the app can't tell whether a new task or note arrived, so it sends it
again with the same key.
"""
from fastapi import HTTPException
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from ..db.models import User
from .auth import require_resource


def find_or_new(db: Session, user: User, model, key: str | None):
    """The row already added under this key, to be updated, or a new one."""
    row = db.query(model).filter_by(client_key=key).first() if key else None
    if row is None:
        return model(client_key=key)
    return require_resource(db, user, model, row.id, 'editor')


def commit_new(db: Session, row) -> None:
    model, key = type(row), row.client_key
    db.add(row)
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        if key and db.query(model).filter_by(client_key=key).first():
            # Both copies arrived at once. The app tries again and finds the other one.
            raise HTTPException(status_code=503, detail='Already being saved') from None
        raise
