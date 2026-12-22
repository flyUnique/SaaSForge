"""The scaffold keeps central audit infrastructure without business producers."""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "backend"


class AuditBusinessBoundaryTest(unittest.TestCase):
    def test_platform_capabilities_have_no_central_audit_dependencies(self):
        violations = []
        for source in BACKEND.rglob("src/main/java/**/*.java"):
            relative = source.relative_to(BACKEND)
            if relative.parts[0] == "saasforge-common":
                continue
            if relative.parts[:2] == ("saasforge-modules", "audit"):
                continue
            if "/app/audit/" in source.as_posix():
                continue
            if "io.saasforge.audit" in source.read_text():
                violations.append(str(relative))
        self.assertEqual([], violations, "Business paths still depend on central audit")

    def test_audit_module_does_not_supply_business_audit_bridges(self):
        violations = []
        audit = BACKEND / "saasforge-modules/audit/src/main"
        for source in audit.rglob("*.java"):
            if "RetentionRunAuditPort" in source.read_text():
                violations.append(str(source.relative_to(BACKEND)))
        self.assertEqual([], violations, "Retention still writes central operation audit")

    def test_central_persistence_and_query_remain_independent_capabilities(self):
        retained = [
            "saasforge-common/src/main/java/io/saasforge/audit/port/AuditRecordWriter.java",
            "saasforge-common/src/main/java/io/saasforge/audit/event/AuditRecordEvent.java",
            "saasforge-modules/audit/src/main/java/io/saasforge/audit/application/SynchronousAuditRecordWriter.java",
            "saasforge-modules/audit/src/main/java/io/saasforge/audit/adapter/event/AuditRecordEventListener.java",
            "saasforge-modules/audit/src/main/java/io/saasforge/audit/adapter/persistence/mybatis/AuditLogMapper.java",
            "saasforge-app/src/main/java/io/saasforge/app/audit/web/AuditLogController.java",
        ]
        for source in retained:
            with self.subTest(source=source):
                self.assertTrue((BACKEND / source).is_file())
        mapper = (BACKEND / retained[-2]).read_text()
        self.assertRegex(mapper, re.compile(r"insert\s+into\s+audit_log", re.IGNORECASE))


if __name__ == "__main__":
    unittest.main()
