from __future__ import annotations

import json

import pytest

from saasforge_external_automation.api.vendor_event import VendorEventBodyError, extract_invocation_body


def test_direct_event_body_is_returned_unchanged() -> None:
    body = b'{"schema_version":"v1","invocation_code":"invocation-00001"}'

    extracted = extract_invocation_body(body)

    assert extracted.body == body
    assert extracted.headers == {}
    assert extracted.wrapper_type == "direct"


def test_tencent_scf_event_body_string_is_extracted_with_nested_headers() -> None:
    envelope = {"schema_version": "v1", "invocation_code": "invocation-00001"}
    vendor_event = {
        "body": json.dumps(envelope, separators=(",", ":")),
        "headers": {"X-SCF-Request-Id": "scf-request-1"},
        "httpMethod": "POST",
        "path": "/",
        "queryString": {},
    }

    extracted = extract_invocation_body(json.dumps(vendor_event).encode("utf-8"))

    assert json.loads(extracted.body.decode("utf-8")) == envelope
    assert extracted.headers == {"x-scf-request-id": "scf-request-1"}
    assert extracted.wrapper_type == "tencent_scf"


def test_vendor_event_body_object_is_encoded_as_invocation_body() -> None:
    envelope = {"schema_version": "v1", "invocation_code": "invocation-00001"}

    extracted = extract_invocation_body(json.dumps({"body": envelope}).encode("utf-8"))

    assert json.loads(extracted.body.decode("utf-8")) == envelope
    assert extracted.wrapper_type == "body_wrapper"


def test_vendor_event_rejects_non_json_body_field() -> None:
    with pytest.raises(VendorEventBodyError):
        extract_invocation_body(b'{"body":true}')
