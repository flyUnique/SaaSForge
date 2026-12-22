"""Wire durations: positive numeric seconds or Java's ISO-8601 Duration text."""
import math
import re

from .security import RuntimeFailure


def duration_seconds(value: object, *, allow_zero: bool = False) -> float:
    seconds = None
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        seconds = float(value)
    elif isinstance(value, str):
        match = re.fullmatch(r'P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d{1,9})?)S)?)?', value)
        if match and any(part is not None for part in match.groups()) and not value.endswith('T'):
            seconds = sum(float(part or 0) * factor for part, factor in zip(match.groups(), (86400, 3600, 60, 1)))
    if seconds is None or not math.isfinite(seconds) or seconds < 0 or (seconds == 0 and not allow_zero):
        raise RuntimeFailure('SANDBOX_DURATION_INVALID', 'duration must be positive numeric seconds or ISO-8601 duration')
    return seconds
