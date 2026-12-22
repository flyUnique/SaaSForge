from __future__ import annotations

import base64
import hashlib
import hmac
import json
import pathlib
import secrets
from typing import Any


def canonical_json_bytes(value: Any) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def sha256_bytes(value: bytes) -> str:
    return "sha256:" + hashlib.sha256(value).hexdigest()


def sha256_json(value: Any) -> str:
    return sha256_bytes(canonical_json_bytes(value))


def operation_digest(envelope: dict[str, Any]) -> str:
    return sha256_json({key: envelope.get(key) for key in ('operation', 'processId', 'snapshotId', 'payload', 'canonicalRequestDigest', 'routeBindingDigest')})


def b64encode(value: bytes) -> str:
    return base64.b64encode(value).decode("ascii")


def b64decode(value: str) -> bytes:
    return base64.b64decode(value.encode("ascii"), validate=True)


def safe_workspace_path(workspace: pathlib.Path, raw_path: str | dict[str, Any] | None) -> pathlib.Path:
    if raw_path is None:
        relative = "."
    elif isinstance(raw_path, dict):
        value = raw_path.get("value")
        relative = value if isinstance(value, str) else "."
    else:
        relative = raw_path
    if not isinstance(relative, str) or relative == "":
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path is invalid", "PERMANENT")
    candidate = pathlib.PurePosixPath(relative.replace("\\", "/"))
    if candidate.is_absolute() or any(part in {"..", ""} for part in candidate.parts if part != "."):
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path escapes the workspace", "PERMANENT")
    resolved = (workspace / pathlib.Path(*[part for part in candidate.parts if part != "."])).resolve()
    root = workspace.resolve()
    if resolved != root and root not in resolved.parents:
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path escapes the workspace", "PERMANENT")
    if resolved.is_symlink():
        raise RuntimeFailure("SANDBOX_FILE_PATH_DENIED", "sandbox workspace path uses a symbolic link", "PERMANENT")
    return resolved


def public_session_descriptor(carrier_agent_id: str, epoch: int) -> dict[str, str | int]:
    public_key = secrets.token_bytes(32)
    encryption_key_id = f"{carrier_agent_id}:{epoch}:{sha256_bytes(public_key)[7:23]}"
    descriptor = {
        "carrierAgentId": carrier_agent_id,
        "epoch": epoch,
        "encryptionKeyId": encryption_key_id,
        "encryptionPublicKey": b64encode(public_key),
    }
    return descriptor | {"descriptorDigest": sha256_json(descriptor)}


def semantic_mac(key: bytes, value: bytes) -> str:
    return "sha256:" + hmac.new(key, value, hashlib.sha256).hexdigest()


class RuntimeFailure(Exception):
    def __init__(
            self,
            code: str,
            safe_message: str,
            category: str = "PERMANENT",
            retryable_before_accept: bool = False
    ) -> None:
        super().__init__(safe_message)
        self.code = code
        self.safe_message = safe_message
        self.category = category
        self.retryable_before_accept = retryable_before_accept

    def error(self) -> dict[str, object]:
        return {
            "code": self.code,
            "category": self.category,
            "safeMessage": self.safe_message,
            "retryableBeforeAccept": self.retryable_before_accept,
        }
