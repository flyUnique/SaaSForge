import json
from pathlib import Path
from typing import Any

import pytest
from pydantic import ValidationError

from saasforge_external_automation.api.contracts import ManagedInvocationEnvelope
from saasforge_external_automation.api.writeback import ResultEnvelope


MAX_PROVIDER_BODY_BYTES = 256 * 1024


def test_invocation_envelope_example_matches_python_contract() -> None:
    example_path = _contract_path("managed-function/examples/invocation-envelope-v1.json")
    example = _load_json(example_path)

    envelope = ManagedInvocationEnvelope.model_validate(example)

    assert envelope.job_id == "9007199254740993"
    assert isinstance(example["jobId"], str)
    assert envelope.model_dump(mode="json", by_alias=True, exclude_none=True) == example
    assert example_path.stat().st_size < MAX_PROVIDER_BODY_BYTES


def test_result_writeback_example_matches_python_contract() -> None:
    example_path = _contract_path("examples/result-writeback-v1.json")
    example = _load_json(example_path)

    envelope = ResultEnvelope.model_validate(example)

    assert envelope.executionStatus == "COMPLETED"
    assert envelope.result is not None
    assert envelope.result["outcome"] == "SUCCEEDED"
    assert not _contains_key(example, "token")
    assert envelope.model_dump(mode="json", exclude_none=True) == example
    assert example_path.stat().st_size < MAX_PROVIDER_BODY_BYTES


def test_invocation_contract_rejects_unknown_fields() -> None:
    example = _load_json(_contract_path("managed-function/examples/invocation-envelope-v1.json"))
    example["unexpected"] = True

    with pytest.raises(ValidationError):
        ManagedInvocationEnvelope.model_validate(example)

    nested = _load_json(_contract_path("managed-function/examples/invocation-envelope-v1.json"))
    nested["writeback"] = {
        "baseUrl": "https://writeback.example.invalid",
        "token": "example.invalid.task-scoped-token-value",
        "expiresAt": "2026-07-24T15:02:00Z",
        "unexpected": True,
    }

    with pytest.raises(ValidationError):
        ManagedInvocationEnvelope.model_validate(nested)


def test_result_contract_requires_stable_failure_fields() -> None:
    failed = ResultEnvelope.model_validate(
        {
            "schemaVersion": "v1",
            "executionStatus": "FAILED",
            "runtimeRequestId": "runtime-request-0002",
            "retryable": True,
            "safeErrorSummary": "remote registry is temporarily unavailable",
        }
    )

    assert failed.result is None
    assert failed.retryable is True
    assert failed.safeErrorSummary == "remote registry is temporarily unavailable"


def test_schema_documents_are_strict_at_owned_boundaries() -> None:
    invocation_schema = _load_json(_contract_path("managed-function/invocation-envelope-v1.schema.json"))
    result_schema = _load_json(_contract_path("result-writeback-v1.schema.json"))

    assert invocation_schema["additionalProperties"] is False
    assert invocation_schema["properties"]["writeback"]["additionalProperties"] is False
    assert result_schema["additionalProperties"] is False
    assert result_schema["properties"]["result"]["additionalProperties"] is False


def _load_json(path: Path) -> dict[str, Any]:
    return json.loads(path.read_text(encoding="utf-8"))


def _contract_path(relative: str) -> Path:
    return _repo_root() / "docs" / "foundation" / "cloud-function" / "contracts" / relative


def _repo_root() -> Path:
    current = Path(__file__).resolve()
    for candidate in [current, *current.parents]:
        if (candidate / ".git").exists():
            return candidate
    raise RuntimeError("repository root not found")


def _contains_key(value: Any, key: str) -> bool:
    if isinstance(value, dict):
        return key in value or any(_contains_key(child, key) for child in value.values())
    if isinstance(value, list):
        return any(_contains_key(child, key) for child in value)
    return False
