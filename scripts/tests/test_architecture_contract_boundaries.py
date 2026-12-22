"""Architecture contracts: stable mechanism must not depend on concrete adapters."""
import pathlib
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]


# Spring ordering strings do not create a compile-time dependency.
_NON_CODE = re.compile(
    r'//[^\n\r]*|/\*.*?\*/|"""(?:\\.|(?!""").)*"""|'
    r'"(?:\\.|[^"\\])*"|'
    r"'(?:\\.|[^'\\])*'",
    re.DOTALL,
)
_IMPORT = re.compile(r"\bimport\s+(?:static\s+)?([\w$]+(?:\s*\.\s*[\w$]+)+)")
_QUALIFIED = re.compile(r"\bcom\s*\.\s*yzf\s*\.\s*saasforge(?:\s*\.\s*[\w$]+)+")


def java_references(text):
    """Keep all explicit imports and inline references to platform classes."""
    code = _NON_CODE.sub(" ", text)
    return {re.sub(r"\s+", "", name) for name in _IMPORT.findall(code) + _QUALIFIED.findall(code)}


def module_dependencies(pom, *, production=False):
    return {
        dep.findtext("{*}artifactId")
        for dep in pom.findall("{*}dependencies/{*}dependency")
        if dep.findtext("{*}groupId") in {"io.saasforge", "${project.groupId}"}
        and (not production or dep.findtext("{*}scope", "compile") in {"compile", "provided"})
    }


class ArchitectureContractBoundariesTest(unittest.TestCase):
    def test_recognizes_static_and_inline_references_without_data_or_comments(self):
        text = '''
            import example.product.Model;
            import static io.saasforge.one.Outer.Inner.call;
            // io.saasforge.other.Line.ignore();
            /* io.saasforge.other.Block.ignore(); */
            var content = """
                io.saasforge.other.Example.data()
                """;
            char delimiter = '"';
            var order = "io.saasforge.other.Order";
            return io.saasforge.two.Helper
                    .apply(value);
        '''
        self.assertEqual({
            "example.product.Model",
            "io.saasforge.one.Outer.Inner.call",
            "io.saasforge.two.Helper.apply",
        }, java_references(text))

    def test_main_classes_require_dependencies_on_the_compile_classpath(self):
        entries = ""
        for name in ("default", "provided", "runtime", "test"):
            scope = "" if name == "default" else f"<scope>{name}</scope>"
            entries += f"<dependency><groupId>io.saasforge</groupId><artifactId>{name}</artifactId>{scope}</dependency>"
        pom = ET.fromstring(f"<project><dependencies>{entries}</dependencies></project>")
        self.assertEqual({"default", "provided", "runtime", "test"}, module_dependencies(pom))
        self.assertEqual({"default", "provided"}, module_dependencies(pom, production=True))

    def test_core_domain_and_port_do_not_import_adapters(self):
        violations = []
        for source in (ROOT / "backend").rglob("src/main/java/**/*.java"):
            text = source.read_text()
            package = re.search(r"^package ([^;]+);", text, re.M)
            if package and set(package.group(1).split(".")) & {"core", "domain", "port"}:
                if any(name.startswith("io.saasforge.") and ".adapter." in name and name != package[1]
                       for name in java_references(text)):
                    violations.append(str(source.relative_to(ROOT)))
        self.assertEqual([], violations)

    def test_internal_imports_have_direct_maven_dependencies_and_no_cycles(self):
        modules, symbols, sources = {}, {}, []
        for pom in (ROOT / "backend").rglob("pom.xml"):
            if "target" in pom.parts:
                continue
            xml = ET.parse(pom)
            name = xml.findtext("{*}artifactId")
            dependencies = module_dependencies(xml, production=True)
            modules[name] = module_dependencies(xml)
            for source in (pom.parent / "src/main/java").rglob("*.java"):
                text = source.read_text()
                package = re.search(r"^package ([^;]+);", text, re.M)
                if package:
                    symbols[package.group(1) + "." + source.stem] = name
                    sources.append((source, name, dependencies, java_references(text)))
        missing = set()
        for source, name, dependencies, references in sources:
            for imported in references:
                while imported and imported not in symbols:
                    imported = imported.rpartition(".")[0]
                owner = symbols.get(imported)
                if owner and owner != name and owner not in dependencies:
                    missing.add((name, owner, str(source.relative_to(ROOT))))
        self.assertEqual(set(), missing)
        checked = set()
        def visit(name, path):
            self.assertNotIn(name, path, "Maven dependency cycle: " + str(path + [name]))
            if name in checked:
                return
            for dependency in modules[name] & modules.keys():
                visit(dependency, path + [name])
            checked.add(name)
        for name in modules:
            visit(name, [])

    def test_no_ordinary_body_ttl_erasure_entry_points(self):
        retired = [
            "backend/saasforge-app/src/main/java/io/saasforge/app/knowledge/jobs/KnowledgeRetentionReconciliation.java",
            "backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImStreamRetentionReconciliation.java",
        ]
        self.assertEqual([], [p for p in retired if (ROOT / p).exists()])
        source_policy = ROOT / "backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/session/AgentSessionSourceMapper.java"
        self.assertNotRegex(source_policy.read_text(), r"(?i)(?:payload\s*=\s*null|redactState|redactWorkspace|redactOutputs)")

if __name__ == "__main__":
    unittest.main()
