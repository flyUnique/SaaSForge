import re


def require_positive_id(value: object) -> str:
    """Canonical wire representation shared by IDs, material versions and binding generations."""
    if not isinstance(value, str) or re.fullmatch(r"[1-9][0-9]{0,18}", value) is None or int(value) > 9223372036854775807:
        raise ValueError("internal ID must be a positive canonical Long string")
    return value
