"""Read lossless, bounded process output from the private spool."""

import base64
import pathlib
import re
from typing import Any

from .security import RuntimeFailure


CURSOR = re.compile(r"^(0|[1-9][0-9]{0,18}):(0|[1-9][0-9]{0,18})$")


def read_output(process: dict[str, Any], payload: dict[str, Any], *, readers_present: bool) -> dict[str, Any]:
    cursor = payload.get("cursor", "0:0")
    if cursor is None:
        cursor = "0:0"
    if not isinstance(cursor, str) or not CURSOR.fullmatch(cursor):
        raise RuntimeFailure("SANDBOX_PROCESS_OUTPUT_CURSOR_INVALID", "sandbox output cursor is invalid")
    offsets = [int(value) for value in cursor.split(":")]
    budget = payload.get("maxBytes", 65536)
    if isinstance(budget, bool) or not isinstance(budget, int) or not 1 <= budget <= 65536:
        raise RuntimeFailure("SANDBOX_PROCESS_OUTPUT_LIMIT_INVALID", "sandbox output byte budget must be between 1 and 65536")
    directory = pathlib.Path(process["stdout_path"]).parent
    complete = (directory / "output.complete").is_file()
    gap = process["status"] == "UNKNOWN" or (directory / "output.gap").exists()
    if process["status"] == "EXITED" and not readers_present and not complete:
        gap = True
    chunks = [b"", b""]
    handles = []
    sizes = []
    try:
        for stream in ("stdout", "stderr"):
            try:
                handle = pathlib.Path(process[f"{stream}_path"]).open("rb")
                handles.append(handle)
                handle.seek(0, 2)
                sizes.append(handle.tell())
            except OSError:
                handles.append(None)
                sizes.append(0)
                gap = True
        if not gap and any(offset > size for offset, size in zip(offsets, sizes)):
            raise RuntimeFailure("SANDBOX_PROCESS_OUTPUT_CURSOR_INVALID", "sandbox output cursor exceeds retained output")
        available = [max(0, size - offset) for size, offset in zip(sizes, offsets)]
        # Preserve progress on stderr even under continuous stdout production.
        stderr_budget = min(available[1], budget // 2)
        stdout_budget = min(available[0], budget - stderr_budget)
        stderr_budget = min(available[1], budget - stdout_budget)
        for index, allowance in enumerate((stdout_budget, stderr_budget)):
            if handles[index] is not None:
                handles[index].seek(offsets[index])
                chunks[index] = handles[index].read(allowance)
                offsets[index] += len(chunks[index])
    except OSError:
        gap = True
    finally:
        for handle in handles:
            if handle is not None:
                handle.close()
    return {
        "stdoutBase64": base64.b64encode(chunks[0]).decode("ascii"),
        "stderrBase64": base64.b64encode(chunks[1]).decode("ascii"),
        "nextCursor": f"{offsets[0]}:{offsets[1]}",
        "eof": not gap and complete and process["status"] == "EXITED" and offsets == sizes,
        "truncated": (directory / "output.truncated").exists(),
        "gap": gap,
        "attached": not gap,
    }
