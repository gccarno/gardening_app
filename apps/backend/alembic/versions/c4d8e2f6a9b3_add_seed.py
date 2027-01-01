"""add seed: the packets each person has

Revision ID: c4d8e2f6a9b3
Revises: a7c3e9d1f5b2
Create Date: 2027-01-01 00:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = 'c4d8e2f6a9b3'
down_revision: Union[str, None] = 'a7c3e9d1f5b2'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        'seed',
        sa.Column('id', sa.Integer(), nullable=False),
        sa.Column('user_id', sa.Integer(), nullable=False),
        sa.Column('library_id', sa.Integer(), nullable=True),
        sa.Column('name', sa.String(length=100), nullable=False),
        sa.Column('variety', sa.String(length=100), nullable=True),
        sa.Column('amount', sa.String(length=10), nullable=False),
        sa.Column('packet_year', sa.Integer(), nullable=True),
        sa.Column('notes', sa.Text(), nullable=True),
        sa.Column('sow_indoor_weeks', sa.Integer(), nullable=True),
        sa.Column('direct_sow_offset', sa.Integer(), nullable=True),
        sa.Column('photo', sa.String(length=200), nullable=True),
        sa.Column('created_at', sa.DateTime(), nullable=False),
        sa.ForeignKeyConstraint(['library_id'], ['plant_library.id']),
        sa.ForeignKeyConstraint(['user_id'], ['app_user.id']),
        sa.PrimaryKeyConstraint('id'),
    )
    op.create_index('ix_seed_library_id', 'seed', ['library_id'])
    op.create_index('ix_seed_user_id', 'seed', ['user_id'])


def downgrade() -> None:
    op.drop_table('seed')
