"""The sowing dates migration fills blanks and never changes dates already there."""
import importlib.util
from pathlib import Path

from alembic.migration import MigrationContext
from alembic.operations import Operations

from apps.backend.app.db.models import PlantLibrary

_PATH = (Path(__file__).resolve().parents[2]
         / 'apps/backend/alembic/versions/a7c3e9d1f5b2_add_sowing_dates.py')


def _dates(entry):
    return entry.sow_indoor_weeks, entry.direct_sow_offset, entry.transplant_offset


def test_fills_only_entries_without_dates(db):
    spec = importlib.util.spec_from_file_location('sowing_dates', _PATH)
    migration = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(migration)

    blank = PlantLibrary(name='Cantaloupe')
    partly = PlantLibrary(name='Okra', direct_sow_offset=5)
    other = PlantLibrary(name='Okra Burgundy')
    db.add_all([blank, partly, other])
    db.flush()

    with Operations.context(MigrationContext.configure(db.connection())):
        migration.upgrade()
    db.expire_all()

    assert _dates(blank) == (4, 2, 2)
    assert _dates(partly) == (None, 5, None)
    assert _dates(other) == (None, None, None)
