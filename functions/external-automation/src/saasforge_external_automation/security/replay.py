import threading
from collections.abc import Callable
from typing import Any, Protocol


class NonceReplayStore(Protocol):
    """Atomically consumes a nonce for the requested TTL before a site adapter can execute."""

    def consume(self, nonce: str, ttl_seconds: int) -> bool:
        ...


class InMemoryNonceReplayStore:
    """Thread-safe test-only store; production must use RedisNonceReplayStore."""

    def __init__(self, now_epoch: Callable[[], int]) -> None:
        self._now_epoch = now_epoch
        self._values: dict[str, int] = {}
        self._lock = threading.Lock()

    def consume(self, nonce: str, ttl_seconds: int) -> bool:
        with self._lock:
            now = self._now_epoch()
            self._values = {value: expires_at for value, expires_at in self._values.items() if expires_at > now}
            if nonce in self._values:
                return False
            self._values[nonce] = now + max(ttl_seconds, 1)
            return True


class RedisNonceReplayStore:
    """Shared Redis SET NX + expiry store that remains correct across function instances."""

    def __init__(self, redis_url: str, key_prefix: str = "saasforge:external-automation:nonce:") -> None:
        if not redis_url:
            raise ValueError("replay Redis URL is required")
        try:
            import redis
        except ImportError as exc:
            raise RuntimeError("redis package is required for the production nonce replay store") from exc
        self._client: Any = redis.Redis.from_url(redis_url, decode_responses=True)
        self._key_prefix = key_prefix

    def consume(self, nonce: str, ttl_seconds: int) -> bool:
        return bool(self._client.set(self._key_prefix + nonce, "1", nx=True, ex=max(ttl_seconds, 1)))
