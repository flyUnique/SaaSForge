import pytest


@pytest.fixture(autouse=True)
def explicit_test_execution_mode(monkeypatch):
    # The host-process adapter is deliberately selected only by these unit tests.
    monkeypatch.setenv('SANDBOX_EXECUTION_BACKEND', 'trusted-local')
    monkeypatch.setenv('SANDBOX_ALLOW_TRUSTED_LOCAL_TEST_BACKEND', 'true')
    monkeypatch.setenv('SANDBOX_RUNTIME_TOKEN', 'test-control-token')
