from __future__ import annotations

import json
import os
import pathlib
from typing import Any

from jsonschema import Draft202012Validator
from jsonschema import FormatChecker


CONTRACTS_RELATIVE_DIR = pathlib.Path("docs/foundation/sandbox/contracts/v1")
OPERATION_ENVELOPE_SCHEMA = "operation-envelope.schema.json"
DECIMAL_ID_FIELDS = {
    "operationId",
    "sandboxId",
    "processId",
    "snapshotId",
    "tenantId",
    "sourceAppId",
    "fencingToken",
}


def repo_root() -> pathlib.Path:
    current = pathlib.Path(__file__).resolve()
    for candidate in (current, *current.parents):
        if (candidate / CONTRACTS_RELATIVE_DIR / OPERATION_ENVELOPE_SCHEMA).is_file():
            return candidate
    raise RuntimeError("repository root not found")


def contracts_dir() -> pathlib.Path:
    override = os.environ.get("SANDBOX_CONTRACTS_DIR")
    if override:
        path = pathlib.Path(override).resolve()
        if not (path / OPERATION_ENVELOPE_SCHEMA).is_file():
            raise RuntimeError("configured sandbox contract directory is invalid")
        return path
    return repo_root() / CONTRACTS_RELATIVE_DIR


def load_contract_fixture(relative_path: str) -> dict[str, Any]:
    path = pathlib.Path(relative_path)
    if path.is_absolute() or ".." in path.parts:
        raise ValueError("contract fixture path must stay under the contract directory")
    with (contracts_dir() / path).open(encoding="utf-8") as handle:
        document = json.load(handle)
    if not isinstance(document, dict):
        raise ValueError("contract fixture must be a JSON object")
    return document


def operation_envelope_schema() -> dict[str, Any]:
    return load_contract_fixture(OPERATION_ENVELOPE_SCHEMA)


ALLOWED_ENVELOPE_FIELDS = frozenset(operation_envelope_schema()["properties"])


def operation_codes() -> tuple[str, ...]:
    return tuple(operation_envelope_schema()["$defs"]["operationCode"]["enum"])


def validate_operation_envelope(document: dict[str, Any]) -> list[str]:
    schema = operation_envelope_schema()
    validator = Draft202012Validator(schema, format_checker=FormatChecker())
    errors = [_format_error(error) for error in validator.iter_errors(document)]
    for field in sorted(DECIMAL_ID_FIELDS & document.keys()):
        if not isinstance(document[field], str):
            errors.append(f"{field}: decimal IDs must be strings")
    return sorted(errors)


def _format_error(error: Any) -> str:
    location = ".".join(str(part) for part in error.absolute_path)
    if not location:
        return error.message
    return f"{location}: {error.message}"
