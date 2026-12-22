"""Transient file-parse-tool/v1 transport helpers for managed functions and Sandbox code."""

import copy
import hashlib
import json
import re
from datetime import datetime, timezone
from urllib.parse import urlsplit
from urllib.request import Request, build_opener, HTTPRedirectHandler

VERSION = "file-parse-tool/v1"
MAX_ENVELOPE = 1_048_576


class ContractError(ValueError):
    """A safe contract rejection. Messages never include URLs, headers, bodies or credentials."""


def _require(condition):
    if not condition:
        raise ContractError("Invalid file-parse-tool/v1 contract")


def _keys(value, required, optional=()):
    _require(isinstance(value, dict) and set(required) <= value.keys() <= set(required) | set(optional))


def _integer(value, minimum=1, maximum=9_223_372_036_854_775_807):
    _require(isinstance(value, str) and re.fullmatch(r"0|[1-9][0-9]{0,18}", value) is not None)
    parsed = int(value); _require(minimum <= parsed <= maximum)
    return parsed


def _time(value):
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
        _require(parsed.tzinfo is not None)
        return parsed
    except (ValueError, TypeError, AttributeError):
        raise ContractError("Invalid Tool timestamp") from None


def _hash(value):
    _require(isinstance(value, str) and re.fullmatch(r"[a-f0-9]{64}", value) is not None)


def _json(value):
    try:
        result = json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
        _require(len(result.encode("utf-8")) <= MAX_ENVELOPE)
        return result
    except (TypeError, ValueError, RecursionError):
        raise ContractError("Invalid Tool JSON") from None


def _unique(pairs):
    result = {}
    for key, value in pairs:
        _require(key not in result); result[key] = value
    return result


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *_):
        raise ContractError("Tool transport redirect rejected")


class Invocation:
    """An immutable received identity; local helpers grant no server acceptance or replay authority."""

    def __init__(self, value, clock):
        self._value = copy.deepcopy(value)
        self._clock = clock
        self._validate()

    @classmethod
    def from_json(cls, source, *, clock=lambda: datetime.now(timezone.utc)):
        try:
            _require(isinstance(source, str) and len(source.encode("utf-8")) <= MAX_ENVELOPE)
            value = json.loads(source, object_pairs_hook=_unique, parse_constant=lambda _: _require(False))
            return cls(value, clock)
        except (ValueError, TypeError, KeyError, AttributeError, OverflowError, RecursionError):
            raise ContractError("Invalid file-parse-tool/v1 invocation") from None

    @property
    def input(self):
        return copy.deepcopy(self._value["input"])

    @property
    def identity(self):
        return copy.deepcopy(self._value["identity"])

    def _active(self, expiry=None):
        end = _time(self._value["identity"]["deadline"])
        if expiry is not None: end = min(end, _time(expiry))
        remaining = (end - self._clock()).total_seconds()
        _require(remaining > 0)
        return min(remaining, _integer(self._value["limits"]["timeoutSeconds"]))

    def _validate(self):
        v = self._value
        _keys(v, ("contractVersion", "identity", "input", "limits", "inputs", "outputs"))
        _require(v["contractVersion"] == VERSION)
        i = v["identity"]
        _keys(i, ("invocationCode", "owner", "flowRunId", "nodeId", "attemptId", "nodeAttempt", "ownerGeneration",
                  "flowGeneration", "parentJobId", "jobId", "jobAttempt", "executionWindowNo", "toolCode", "toolVersion",
                  "toolDigest", "inputDigest", "nativeReference", "issuedAt", "deadline"),
              ("stageReceiptId", "rootSupervisionGeneration", "rootSupervisionAttempt"))
        for name in ("flowRunId", "nodeId", "attemptId", "parentJobId", "jobId"):
            _integer(i[name])
        for name in ("ownerGeneration", "flowGeneration"):
            _integer(i[name], 0 if name == "ownerGeneration" else 1)
        for name in ("nodeAttempt", "jobAttempt", "executionWindowNo"):
            _require(type(i[name]) is int and i[name] > 0)
        _require(i["nodeAttempt"] <= 3)
        for name in ("toolDigest", "inputDigest"): _hash(i[name])
        _require(isinstance(i["invocationCode"], str) and re.fullmatch(r"[A-Za-z0-9:._-]{1,200}", i["invocationCode"]) is not None)
        for name in ("toolCode", "toolVersion"):
            _require(isinstance(i[name], str) and 0 < len(i[name]) <= 160)
        owner = i["owner"]; kind = owner.get("ownerKind")
        common = ("ownerKind", "scope", "owningStage")
        if kind == "PRODUCTION_STAGE":
            _keys(owner, common + ("requestId",), ("projectionGroupId",))
        elif kind == "PRODUCTION_UNIT":
            _keys(owner, common + ("requestId", "unitId", "originalRootUnitId", "purpose"), ("repairRoundCode", "repairSourceDigest"))
        else:
            _require(kind == "DEBUG_CASE")
            _keys(owner, common + ("runId", "runCaseId", "side", "rootCode", "purpose", "sidePlanDigest"), ("repairRoundCode", "repairSourceDigest"))
            _require(owner["side"] in ("BASELINE", "CANDIDATE")); _hash(owner["sidePlanDigest"])
        _keys(owner["scope"], ("tenantId", "sourceAppId"))
        for value in owner["scope"].values(): _integer(value)
        for name in ("requestId", "unitId", "originalRootUnitId", "runId", "runCaseId", "projectionGroupId"):
            if owner.get(name) is not None: _integer(owner[name])
        if kind == "DEBUG_CASE":
            _require(all(i.get(k) is None for k in ("stageReceiptId", "rootSupervisionGeneration", "rootSupervisionAttempt")))
        else:
            _integer(i.get("stageReceiptId"))
            if kind == "PRODUCTION_UNIT":
                _integer(i.get("rootSupervisionGeneration"), 0)
                _require(type(i.get("rootSupervisionAttempt")) is int and i["rootSupervisionAttempt"] > 0)
            else: _require(i.get("rootSupervisionGeneration") is None and i.get("rootSupervisionAttempt") is None)
        native = i["nativeReference"]
        _keys(native, ("kind", "id", "use", "slot", "targetBindingDigest"))
        _integer(native["id"]); _hash(native["targetBindingDigest"])
        _require(native["kind"] in ("MANAGED_FUNCTION_INVOCATION", "SANDBOX_EXECUTION") and native["use"] == "DISPATCH")
        _keys(v["input"], ("values", "parameters", "artifacts"))
        _require(isinstance(v["input"]["values"], dict) and isinstance(v["input"]["parameters"], dict) and v["input"]["artifacts"] == [])
        limits = v["limits"]; _keys(limits, ("maximumPages", "maximumArtifacts", "maximumBytes", "timeoutSeconds"))
        for name in ("maximumPages", "maximumArtifacts"): _require(type(limits[name]) is int and 0 < limits[name] <= (20 if name == "maximumPages" else 64))
        maximum = _integer(limits["maximumBytes"], 1, 20_971_520); _integer(limits["timeoutSeconds"], 1, 300)
        issued, deadline = _time(i["issuedAt"]), _time(i["deadline"])
        _require((deadline - issued).total_seconds() >= _integer(limits["timeoutSeconds"]))
        _require(isinstance(v["inputs"], list) and len(v["inputs"]) <= 10000)
        _require(isinstance(v["outputs"], list) and len(v["outputs"]) <= min(256, limits["maximumArtifacts"]))
        codes, slots, reserved = set(), set(), 0
        for output in v["outputs"]:
            _keys(output, ("fileCode", "artifactRole", "slotCode", "uploadUrl", "method", "uploadHeaders", "allowedContentTypes", "maximumBytes", "required", "expiresAt"))
            _require(output["fileCode"] not in codes and output["slotCode"] not in slots and output["method"] in ("PUT", "POST") and type(output["required"]) is bool)
            codes.add(output["fileCode"]); slots.add(output["slotCode"])
            reserved += _integer(output["maximumBytes"]); _require(reserved <= maximum)
            _require(isinstance(output["allowedContentTypes"], list) and bool(output["allowedContentTypes"]))
            self._transport(output, "uploadUrl", "uploadHeaders", issued, deadline)
        for source in v["inputs"]:
            _keys(source, ("fileCode", "artifactRole", "safeFilename", "contentType", "sizeBytes", "checksumSha256", "downloadUrl", "downloadHeaders", "expiresAt"))
            _integer(source["sizeBytes"], 0, maximum); _hash(source["checksumSha256"])
            self._transport(source, "downloadUrl", "downloadHeaders", issued, deadline)
        self._active()

    def _transport(self, value, url_key, headers_key, issued, deadline):
        url = urlsplit(value[url_key]); headers = value[headers_key]
        _require(url.scheme in ("http", "https") and bool(url.hostname) and not url.username and not url.password and not url.fragment)
        _require(isinstance(headers, dict) and all(isinstance(k, str) and isinstance(v, str) and "\r" not in k + v and "\n" not in k + v for k, v in headers.items()))
        _require(issued < _time(value["expiresAt"]) <= deadline)

    def _request(self, request, expiry, maximum):
        try:
            with build_opener(_NoRedirect()).open(request, timeout=self._active(expiry)) as response:
                _require(200 <= response.status < 300)
                body = response.read(maximum + 1); _require(len(body) <= maximum)
                return body
        except ContractError: raise
        except Exception:
            raise ContractError("Tool transport failed") from None

    def download(self, index):
        _require(type(index) is int and 0 <= index < len(self._value["inputs"]))
        source = self._value["inputs"][index]; size = _integer(source["sizeBytes"], 0)
        body = self._request(Request(source["downloadUrl"], headers=source["downloadHeaders"]), source["expiresAt"], size)
        _require(len(body) == size and hashlib.sha256(body).hexdigest() == source["checksumSha256"])
        return body

    def output_statement(self, slot, body, content_type):
        found = [v for v in self._value["outputs"] if v["slotCode"] == slot]; _require(len(found) == 1)
        output = found[0]; _require(isinstance(body, bytes) and len(body) <= _integer(output["maximumBytes"]) and content_type in output["allowedContentTypes"])
        return {"slotCode": slot, "artifact": {"fileCode": output["fileCode"], "artifactRole": output["artifactRole"],
                "contentType": content_type, "sizeBytes": str(len(body)), "checksumSha256": hashlib.sha256(body).hexdigest()}}

    def upload(self, slot, body, content_type):
        result = self.output_statement(slot, body, content_type)
        output = next(v for v in self._value["outputs"] if v["slotCode"] == slot)
        headers = {**output["uploadHeaders"], "Content-Type": content_type}
        self._request(Request(output["uploadUrl"], data=body, headers=headers, method=output["method"]), output["expiresAt"], 65536)
        return result

    def _outputs(self, outputs, require_all):
        outputs = list(outputs); completed = set()
        for output in outputs:
            _keys(output, ("slotCode", "artifact")); slot = output["slotCode"]
            reserved = [v for v in self._value["outputs"] if v["slotCode"] == slot]
            _require(len(reserved) == 1 and slot not in completed); completed.add(slot)
            artifact = output["artifact"]; expected = reserved[0]
            _keys(artifact, ("fileCode", "artifactRole", "contentType", "sizeBytes", "checksumSha256"))
            _require(artifact["fileCode"] == expected["fileCode"] and artifact["artifactRole"] == expected["artifactRole"]
                     and artifact["contentType"] in expected["allowedContentTypes"])
            _require(_integer(artifact["sizeBytes"], 0) <= _integer(expected["maximumBytes"])); _hash(artifact["checksumSha256"])
        _require(not require_all or all(not v["required"] or v["slotCode"] in completed for v in self._value["outputs"]))
        return outputs

    def fail(self, kind, code, *, outputs=(), content_reasons=(), evidence_slots=()):
        _require(kind in ("HARD", "TEMPORARY", "UNKNOWN", "CONTENT") and isinstance(code, str) and re.fullmatch(r"[A-Z][A-Z0-9_]{0,127}", code) is not None)
        outputs = self._outputs(outputs, False)
        reasons, evidence = set(content_reasons), set(evidence_slots)
        if kind == "CONTENT":
            _require(bool(reasons) and reasons <= {"FIELD_MISSING", "AMBIGUOUS_LAYOUT"} and bool(evidence)
                     and evidence <= {v["slotCode"] for v in outputs})
        else: _require(not reasons and not evidence)
        return _json({"contractVersion": VERSION, "identity": self.identity, "result": {"value": None,
                      "failure": {"kind": kind, "code": code, "contentReasons": sorted(reasons), "evidenceSlots": sorted(evidence)}}, "outputs": outputs})

    def complete(self, value, outputs=()):
        outputs = self._outputs(outputs, True)
        _require(len(_json(value).encode("utf-8")) <= 262144)
        return _json({"contractVersion": VERSION, "identity": self.identity, "result": {"value": value, "failure": None}, "outputs": list(outputs)})

    def __repr__(self):
        return "Invocation(file-parse-tool/v1, transport=<redacted>)"
