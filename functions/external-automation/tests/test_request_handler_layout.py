from saasforge_external_automation.api.request_handler import ExternalAutomationHandler
from saasforge_external_automation.infrastructure.runtime import main


def test_api_and_runtime_entrypoints_have_separate_modules() -> None:
    assert ExternalAutomationHandler.__module__ == "saasforge_external_automation.api.request_handler"
    assert main.__module__ == "saasforge_external_automation.infrastructure.runtime"
