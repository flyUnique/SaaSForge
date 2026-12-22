import io
import json
import logging

import pytest

from saasforge_external_automation.infrastructure.observability import configure_logging, event, exception_event


def test_event_emits_json_and_redacts_sensitive_fields() -> None:
    stream = io.StringIO()
    logger = _logger(stream)

    event(
        logger,
        "request_validated",
        job_id="1001",
        parameter_count=1,
        password="must-not-appear",
        credential_lease="must-not-appear",
    )

    payload = json.loads(stream.getvalue())
    assert payload["event"] == "request_validated"
    assert payload["job_id"] == "1001"
    assert payload["parameter_count"] == 1
    assert payload["redacted_field_count"] == 2
    assert "must-not-appear" not in stream.getvalue()


def test_event_redacts_async_writeback_sensitive_boundaries() -> None:
    stream = io.StringIO()
    logger = _logger(stream)

    event(
        logger,
        "async_invocation_started",
        async_enabled=True,
        invocation_suffix="00000001",
        url_query="token=must-not-appear",
        checkpoint="must-not-appear",
        pending_result="must-not-appear",
    )

    payload = json.loads(stream.getvalue())
    assert payload["event"] == "async_invocation_started"
    assert payload["async_enabled"] is True
    assert payload["invocation_suffix"] == "00000001"
    assert payload["redacted_field_count"] == 3
    assert "must-not-appear" not in stream.getvalue()


def test_exception_event_omits_exception_message_and_keeps_stack_locations() -> None:
    stream = io.StringIO()
    logger = _logger(stream)

    try:
        raise ValueError("must-not-appear")
    except ValueError:
        exception_event(logger, "operation_execution_failed", job_id="1001")

    payload = json.loads(stream.getvalue())
    assert payload["event"] == "operation_execution_failed"
    assert payload["exception_type"] == "ValueError"
    assert payload["stack"]
    assert "must-not-appear" not in stream.getvalue()


def test_configure_logging_rejects_unknown_level() -> None:
    with pytest.raises(ValueError, match="log level"):
        configure_logging("verbose")


def _logger(stream: io.StringIO) -> logging.Logger:
    logger = logging.getLogger("test.observability")
    logger.handlers.clear()
    logger.propagate = False
    configure_logging("DEBUG", logger=logger, stream=stream)
    return logger
