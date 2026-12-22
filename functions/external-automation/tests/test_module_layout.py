from saasforge_external_automation.api.contracts import ExecutionRequest
from saasforge_external_automation.api.client import SignedFunctionClient
from saasforge_external_automation.security.hmac import sign_request


def test_package_modules_are_canonical() -> None:
    assert ExecutionRequest.__module__ == "saasforge_external_automation.api.contracts"
    assert SignedFunctionClient.__module__ == "saasforge_external_automation.api.client"
    assert sign_request.__module__ == "saasforge_external_automation.security.hmac"
