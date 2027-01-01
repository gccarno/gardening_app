"""add sowing dates for 28 crops

The Calendar tab was empty for these. Only library entries with no sowing dates at all
are filled, so nothing already entered is changed.

Revision ID: a7c3e9d1f5b2
Revises: f3b5d7c9a1e4
Create Date: 2027-01-01 00:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = 'a7c3e9d1f5b2'
down_revision: Union[str, None] = 'f3b5d7c9a1e4'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

# From the Maryland, Utah State and Minnesota extension guides unless noted.
# name, sow_indoor_weeks (before last frost), direct_sow_offset, transplant_offset
# (both weeks from last frost, negative = before)
SOWING_DATES = [
    ('Artichoke', 13, None, -3),  # Set out 3-4 weeks before last frost after 2-3 months indoors
    ('Bok Choy', None, -2, None),  # Maryland: sow from April 1 (last frost April 15)
    ('Collard Greens', 6, None, -2),  # Maryland: indoors from March, out from April; Minnesota: 4 weeks indoors
    ('Endive', None, -2, None),  # Utah: sow about 2 weeks before last frost
    ('Kohlrabi', None, -2, None),  # Utah: 1-2 weeks before last frost; Maryland: from April 1
    ('Mustard Greens', None, -2, None),  # Maryland: sow from April 1
    ('Parsnip', None, -2, None),  # Utah: 2-3 weeks before last frost; Maryland: April
    ('Shallot', None, -3, None),  # Maryland: sow from late March
    ('Turnip', None, -4, None),  # Maryland: sow from mid-March
    ('Edamame', None, 4, None),  # Maryland (soybeans): sow from mid-May
    ('Lima Bean', None, 2, None),  # Utah: about 2 weeks after last frost; Maryland: from mid-May
    ('Okra', None, 2, None),  # Utah and Texas A&M: 2-3 weeks after last frost; Maryland: 4
    ('Acorn Squash', None, 2, None),  # Utah (winter squash): about 2 weeks after last frost; Maryland: 4
    ('Butternut Squash', None, 2, None),  # Utah (winter squash): about 2 weeks after last frost; Maryland: 4
    ('Cantaloupe', 4, 2, 2),  # Minnesota: indoors 2-4 weeks before last frost; Utah: out about 2 weeks after
    ('Tomatillo', 3, None, 2),  # Maryland: indoors from late March, out from May; Minnesota: 4-5 weeks indoors
    ('Tarragon', None, None, 0),  # Utah: plant out after last frost
    ('Marigold', 6, None, 0),  # Minnesota: French marigold 5-6 weeks indoors (African: 9)
    ('Nasturtium', 6, None, 0),  # Minnesota: 5-6 weeks indoors
    ('Scallion', None, -4, None),  # Taken from Utah advice for onion seed
    ('Rhubarb', None, None, -4),  # Crowns. Worked out from northern Utah calendar dates
    ('Fava Bean', None, -4, None),  # Sown when peas are; Maryland peas from mid-March. Purdue page seen only in search results
    ('Marjoram', 7, None, 0),  # Out after frost (Maryland); 6-8 weeks indoors is general herb advice (Minnesota)
    ('Borage', None, 0, None),  # Sow outdoors only (Maryland); timing from Illinois, seen only in search results
    ('Catnip', None, 0, None),  # Iowa State, seen only in search results
    ('Chamomile', 5, None, 0),  # Fine Gardening (a magazine), seen only in search results
    ('Calendula', 6, -1, 0),  # Indoors from Minnesota; outdoor sowing seen only in search results
    ('Zinnia', 4, 0, 0),  # Indoors from Minnesota; outdoor sowing (Utah) seen only in search results
]


def upgrade() -> None:
    conn = op.get_bind()
    fill = sa.text(
        'UPDATE plant_library SET sow_indoor_weeks = :indoors, '
        'direct_sow_offset = :direct, transplant_offset = :transplant '
        'WHERE name = :name AND sow_indoor_weeks IS NULL '
        'AND direct_sow_offset IS NULL AND transplant_offset IS NULL')
    for name, indoors, direct, transplant in SOWING_DATES:
        conn.execute(fill, {'name': name, 'indoors': indoors,
                            'direct': direct, 'transplant': transplant})


def downgrade() -> None:
    # The dates stay: by now they can't be told apart from ones a person entered.
    pass
