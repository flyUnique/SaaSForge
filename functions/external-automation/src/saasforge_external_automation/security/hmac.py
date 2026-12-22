import hashlib
import hmac


TIMESTAMP_HEADER = "X-SaaSForge-Timestamp"
SIGNATURE_HEADER = "X-SaaSForge-Signature"
NONCE_HEADER = "X-SaaSForge-Nonce"


def sign_request(secret: str, timestamp: str, nonce: str, body: bytes) -> str:
    signed = timestamp.encode("ascii") + b"." + nonce.encode("ascii") + b"." + body
    return hmac.new(secret.encode("utf-8"), signed, hashlib.sha256).hexdigest()


def verify_request(
    secret: str,
    timestamp: str | None,
    nonce: str | None,
    signature: str | None,
    body: bytes,
    now_epoch: int,
    max_skew_seconds: int,
) -> bool:
    if timestamp is None or nonce is None or signature is None:
        return False
    try:
        timestamp_value = int(timestamp)
    except ValueError:
        return False
    if abs(now_epoch - timestamp_value) > max_skew_seconds:
        return False
    return hmac.compare_digest(signature, sign_request(secret, timestamp, nonce, body))
