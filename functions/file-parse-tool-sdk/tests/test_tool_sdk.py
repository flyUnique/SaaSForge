import copy
import hashlib
import json
import unittest
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread

from saasforge_file_parse_tool import Invocation, ContractError


NOW = datetime(2026, 11, 1, tzinfo=timezone.utc)


def envelope(base="http://127.0.0.1:1"):
    expiry = (NOW + timedelta(seconds=60)).isoformat().replace("+00:00", "Z")
    source = b"synthetic input"
    return {
        "contractVersion": "file-parse-tool/v1",
        "identity": {
            "invocationCode": "native:1", "owner": {
                "ownerKind": "PRODUCTION_STAGE", "scope": {"tenantId": "7", "sourceAppId": "21"},
                "requestId": "9007199254740993", "owningStage": "PREPROCESS"},
            "flowRunId": "2", "nodeId": "3", "attemptId": "4", "nodeAttempt": 1,
            "ownerGeneration": "0", "flowGeneration": "1", "parentJobId": "5", "jobId": "6",
            "jobAttempt": 1, "executionWindowNo": 1, "stageReceiptId": "8",
            "rootSupervisionGeneration": None, "rootSupervisionAttempt": None,
            "toolCode": "fixture.remote", "toolVersion": "1", "toolDigest": "a" * 64,
            "inputDigest": "b" * 64, "nativeReference": {
                "kind": "MANAGED_FUNCTION_INVOCATION", "id": "9", "use": "DISPATCH",
                "slot": "remote:1", "targetBindingDigest": "c" * 64},
            "issuedAt": NOW.isoformat().replace("+00:00", "Z"), "deadline": expiry},
        "input": {"values": {"numericDomainId": 123}, "parameters": {}, "artifacts": []},
        "limits": {"maximumPages": 1, "maximumArtifacts": 1, "maximumBytes": "1024", "timeoutSeconds": "30"},
        "inputs": [{"fileCode": "source", "artifactRole": "INPUT", "safeFilename": "input.txt",
                    "contentType": "text/plain", "sizeBytes": str(len(source)),
                    "checksumSha256": hashlib.sha256(source).hexdigest(), "downloadUrl": base + "/input",
                    "downloadHeaders": {}, "expiresAt": expiry}],
        "outputs": [{"fileCode": "reserved", "artifactRole": "PREPROCESS_PAGE", "slotCode": "page",
                     "uploadUrl": base + "/output", "method": "PUT", "uploadHeaders": {},
                     "allowedContentTypes": ["text/plain"], "maximumBytes": "1024", "required": True,
                     "expiresAt": expiry}]}


class ToolSdkTest(unittest.TestCase):
    def test_echoes_exact_native_identity_and_never_rewrites_domain_values(self):
        value = envelope()
        invocation = Invocation.from_json(json.dumps(value), clock=lambda: NOW)
        self.assertEqual(invocation.input["values"]["numericDomainId"], 123)
        value["identity"]["owner"]["requestId"] = "999"
        invocation.input["values"]["numericDomainId"] = 999
        output = invocation.output_statement("page", b"result", "text/plain")
        completion = json.loads(invocation.complete({"numericDomainId": 123}, [output]))
        self.assertEqual(completion["identity"]["owner"]["requestId"], "9007199254740993")
        self.assertEqual(completion["result"]["value"]["numericDomainId"], 123)
        self.assertEqual(completion["outputs"][0]["artifact"]["sizeBytes"], "6")

    def test_rejects_old_stage_numeric_native_ids_and_expired_authority(self):
        for change in (
            lambda v: v.update(contractVersion="file-parse-stage/v3"),
            lambda v: v["identity"].update(jobId=6),
            lambda v: v["identity"]["owner"]["scope"].update(sourceAppId=None),
            lambda v: v.update(createdBy="1"),
            lambda v: v["input"].update(artifacts=[{"artifactId": "1"}]),
        ):
            with self.subTest(change=change):
                value = envelope(); change(value)
                with self.assertRaises(ContractError):
                    Invocation.from_json(json.dumps(value), clock=lambda: NOW)
        with self.assertRaises(ContractError):
            Invocation.from_json(json.dumps(envelope()), clock=lambda: NOW + timedelta(minutes=2))

    def test_output_statements_cannot_change_reserved_slots_or_exceed_limits(self):
        invocation = Invocation.from_json(json.dumps(envelope()), clock=lambda: NOW)
        with self.assertRaises(ContractError): invocation.complete({}, [])
        with self.assertRaises(ContractError): invocation.output_statement("unknown", b"x", "text/plain")
        with self.assertRaises(ContractError): invocation.output_statement("page", b"x", "image/png")
        with self.assertRaises(ContractError): invocation.output_statement("page", b"x" * 1025, "text/plain")
        output = invocation.output_statement("page", b"x", "text/plain")
        forged = copy.deepcopy(output); forged["artifact"]["fileCode"] = "foreign"
        with self.assertRaises(ContractError): invocation.complete({}, [forged])
        with self.assertRaises(ContractError): invocation.complete({}, [output, output])

    def test_typed_failures_preserve_unknown_and_require_content_evidence(self):
        invocation = Invocation.from_json(json.dumps(envelope()), clock=lambda: NOW)
        failed = json.loads(invocation.fail("UNKNOWN", "REMOTE_EFFECT_UNKNOWN"))
        self.assertEqual(failed["result"]["failure"]["kind"], "UNKNOWN")
        self.assertIsNone(failed["result"]["value"])
        with self.assertRaises(ContractError): invocation.fail("CONTENT", "NO_TEXT")
        output = invocation.output_statement("page", b"evidence", "text/plain")
        failure = json.loads(invocation.fail("CONTENT", "NO_TEXT", outputs=[output],
                                             content_reasons=["FIELD_MISSING"], evidence_slots=["page"]))
        self.assertEqual(failure["result"]["failure"]["evidenceSlots"], ["page"])
        with self.assertRaises(ContractError): invocation.fail("HARD", "SECRET: https://token")

    def test_late_original_completion_is_a_fact_but_cannot_start_more_transport(self):
        current = [NOW]
        invocation = Invocation.from_json(json.dumps(envelope()), clock=lambda: current[0])
        output = invocation.output_statement("page", b"result", "text/plain")
        current[0] = NOW + timedelta(minutes=2)
        completion = json.loads(invocation.complete(None, [output]))
        self.assertIsNone(completion["result"]["value"])
        self.assertEqual(completion["identity"], envelope()["identity"])
        with self.assertRaises(ContractError): invocation.download(0)
        with self.assertRaises(ContractError): invocation.upload("page", b"late", "text/plain")

    def test_matches_java_transport_ceilings_and_rejects_duplicate_json_keys(self):
        for field, invalid in (("maximumPages", 21), ("maximumArtifacts", 65),
                               ("maximumBytes", "20971521"), ("timeoutSeconds", "301")):
            with self.subTest(field=field):
                value = envelope(); value["limits"][field] = invalid
                expiry = (NOW + timedelta(seconds=600)).isoformat().replace("+00:00", "Z")
                value["identity"]["deadline"] = expiry
                for item in value["inputs"] + value["outputs"]: item["expiresAt"] = expiry
                with self.assertRaises(ContractError): Invocation.from_json(json.dumps(value), clock=lambda: NOW)
        with self.assertRaises(ContractError):
            Invocation.from_json('{"contractVersion":"file-parse-tool/v1","contractVersion":"file-parse-tool/v1"}', clock=lambda: NOW)

    def test_download_verify_upload_and_return_use_real_http_without_logging_urls(self):
        uploaded = []

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                body = b"synthetic input"; self.send_response(200); self.end_headers(); self.wfile.write(body)

            def do_PUT(self):
                uploaded.append(self.rfile.read(int(self.headers["Content-Length"])))
                self.send_response(204); self.end_headers()

            def log_message(self, *_): pass

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = Thread(target=server.serve_forever, daemon=True); thread.start()
        try:
            value = envelope(f"http://127.0.0.1:{server.server_port}")
            invocation = Invocation.from_json(json.dumps(value), clock=lambda: NOW)
            body = invocation.download(0)
            self.assertEqual(body, b"synthetic input")
            output = invocation.upload("page", body.upper(), "text/plain")
            completion = json.loads(invocation.complete({"ok": True}, [output]))
            self.assertEqual(uploaded, [b"SYNTHETIC INPUT"])
            self.assertEqual(completion["outputs"][0]["artifact"]["fileCode"], "reserved")
            value["inputs"][0]["checksumSha256"] = "0" * 64
            with self.assertRaises(ContractError): Invocation.from_json(json.dumps(value), clock=lambda: NOW).download(0)
        finally:
            server.shutdown(); server.server_close(); thread.join()


if __name__ == "__main__": unittest.main()
