"""When to sow, counted in weeks from a garden's last frost."""
from datetime import date, datetime, timedelta
from typing import Optional

from ..db.models import Garden
from .helpers import FROST_DATES

# Sowing a few weeks late is still worth doing; after that, wait for next year.
_LATE = timedelta(weeks=4)


def last_frost(garden: Garden) -> Optional[date]:
    """The day and month matter; the year is just when the date was saved."""
    if garden.last_frost_date:
        return garden.last_frost_date
    zone = ''.join(filter(str.isdigit, garden.usda_zone or ''))
    spring, _ = FROST_DATES.get(zone, (None, None))
    if not spring or spring in ('none', 'rare', 'unknown'):
        return None
    return datetime.strptime(f'{spring} {date.today().year}', '%b %d %Y').date()


def next_date(frost: date, weeks: int) -> date:
    """`weeks` from the last frost, in the coming season."""
    today = date.today()
    day = min(frost.day, 28) if frost.month == 2 else frost.day
    dates = [date(year, frost.month, day) + timedelta(weeks=weeks)
             for year in range(today.year - 1, today.year + 3)]
    return next(d for d in dates if d >= today - _LATE)


def next_sowing(frost: Optional[date], indoor_weeks: Optional[int],
                outdoor_offset: Optional[int]) -> Optional[dict]:
    """Whichever of sowing indoors or outdoors comes up first."""
    if frost is None:
        return None
    options = []
    if indoor_weeks is not None:
        options.append((next_date(frost, -indoor_weeks), 'indoors'))
    if outdoor_offset is not None:
        options.append((next_date(frost, outdoor_offset), 'outdoors'))
    if not options:
        return None
    when, where = min(options)
    return {'date': when.isoformat(), 'where': where}
