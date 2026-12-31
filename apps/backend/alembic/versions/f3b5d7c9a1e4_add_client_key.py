"""add client_key to task and journal_entry

The phone app gives each new task and journal note a key of its own, so one sent twice
over a bad signal is only added once.

Revision ID: f3b5d7c9a1e4
Revises: e8a2c4b6d1f3
Create Date: 2026-12-29 00:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = 'f3b5d7c9a1e4'
down_revision: Union[str, None] = 'e8a2c4b6d1f3'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    for table in ('task', 'journal_entry'):
        op.add_column(table, sa.Column('client_key', sa.String(length=36), nullable=True))
        op.create_index(f'ix_{table}_client_key', table, ['client_key'], unique=True)


def downgrade() -> None:
    for table in ('journal_entry', 'task'):
        op.drop_index(f'ix_{table}_client_key', table_name=table)
        op.drop_column(table, 'client_key')
