import base64

import pytest

from saasforge_external_automation.infrastructure.env_file import (
    EnvFileError,
    load_function_environment,
    parse_env_file_text,
)
from saasforge_external_automation.infrastructure.settings import FunctionSettings


KEY = base64.b64encode(b"x" * 32).decode()


def test_parse_env_file_text_supports_comments_export_and_quotes() -> None:
    values = parse_env_file_text("""
    # comment
    export HOST=127.0.0.1
    PORT=18080 # inline comment
    SIMPLE = value
    QUOTED="value with spaces"
    HASHED='value # still value'
    EMPTY=
    """, source="test.env")

    assert values == {
        "HOST": "127.0.0.1",
        "PORT": "18080",
        "SIMPLE": "value",
        "QUOTED": "value with spaces",
        "HASHED": "value # still value",
        "EMPTY": "",
    }


def test_load_function_environment_keeps_process_values_over_file_values(tmp_path) -> None:
    env_dir = tmp_path / "config" / "env"
    env_dir.mkdir(parents=True)
    (env_dir / ".env.local").write_text("PORT=18080\nHOST=127.0.0.1\n", encoding="utf-8")

    environment = load_function_environment({"PORT": "19090"}, base_dir=tmp_path)

    assert environment["PORT"] == "19090"
    assert environment["HOST"] == "127.0.0.1"


def test_load_function_environment_ignores_missing_default_file(tmp_path) -> None:
    environment = load_function_environment({"PORT": "19090"}, base_dir=tmp_path)

    assert environment["PORT"] == "19090"


def test_load_function_environment_rejects_missing_explicit_file(tmp_path) -> None:
    missing = tmp_path / "missing.env"

    with pytest.raises(EnvFileError, match="does not exist"):
        load_function_environment({"EXTERNAL_AUTOMATION_ENV_FILE": str(missing)}, base_dir=tmp_path)


def test_parse_env_file_text_rejects_invalid_lines_without_leaking_values() -> None:
    with pytest.raises(EnvFileError, match="test.env:2"):
        parse_env_file_text("VALID=value\ninvalid line with secret-value\n", source="test.env")


def test_parse_env_file_text_rejects_invalid_variable_name() -> None:
    with pytest.raises(EnvFileError, match="invalid variable name"):
        parse_env_file_text("1BAD=value\n", source="test.env")


def test_function_settings_can_load_required_values_from_default_env_file(tmp_path) -> None:
    env_dir = tmp_path / "config" / "env"
    env_dir.mkdir(parents=True)
    (env_dir / ".env.test").write_text(
        "\n".join([
            f"EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY={KEY}",
            "HOST=127.0.0.1",
            "PORT=18080",
        ]),
        encoding="utf-8",
    )

    environment = load_function_environment({"EXTERNAL_AUTOMATION_ENV": "test"}, base_dir=tmp_path)
    settings = FunctionSettings.from_environment(environment)

    assert settings.transport_encryption_key == KEY
    assert settings.replay_redis_enabled is False
    assert settings.replay_redis_url is None
    assert settings.host == "127.0.0.1"
    assert settings.port == 18080


def test_handler_main_loads_settings_from_env_file(monkeypatch, tmp_path) -> None:
    from saasforge_external_automation.infrastructure import runtime as handler

    env_file = tmp_path / "function.env"
    env_file.write_text(
        "\n".join([
            f"EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY={KEY}",
            "HOST=127.0.0.1",
            "PORT=18080",
        ]),
        encoding="utf-8",
    )
    captured = {}

    def fake_serve(external_handler, host, port):
        del external_handler
        captured["host"] = host
        captured["port"] = port

    monkeypatch.setenv("EXTERNAL_AUTOMATION_ENV_FILE", str(env_file))
    monkeypatch.setattr(handler, "serve", fake_serve)
    monkeypatch.setattr(
        handler,
        "RedisNonceReplayStore",
        lambda redis_url: (_ for _ in ()).throw(AssertionError("Redis should be disabled by default")),
    )

    handler.main()

    assert captured == {"host": "127.0.0.1", "port": 18080}


def test_handler_main_initializes_redis_only_when_enabled(monkeypatch, tmp_path) -> None:
    from saasforge_external_automation.infrastructure import runtime as handler

    env_file = tmp_path / "function.env"
    env_file.write_text(
        "\n".join([
            f"EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY={KEY}",
            "EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED=true",
            "EXTERNAL_AUTOMATION_REPLAY_REDIS_URL=redis://redis.example/0",
        ]),
        encoding="utf-8",
    )
    captured = {}

    def fake_serve(external_handler, host, port):
        del external_handler
        captured["host"] = host
        captured["port"] = port

    def fake_redis(redis_url):
        captured["redis_url"] = redis_url
        return object()

    monkeypatch.setenv("EXTERNAL_AUTOMATION_ENV_FILE", str(env_file))
    monkeypatch.setattr(handler, "serve", fake_serve)
    monkeypatch.setattr(handler, "RedisNonceReplayStore", fake_redis)

    handler.main()

    assert captured == {"host": "0.0.0.0", "port": 9000, "redis_url": "redis://redis.example/0"}
