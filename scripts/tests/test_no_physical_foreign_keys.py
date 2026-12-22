"""Exercise the DDL gate against source files and the immutable delivered baselines."""
import hashlib
import importlib.util
import pathlib
import subprocess
import tempfile
import unittest
from unittest.mock import patch

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("no_foreign_keys", ROOT / "scripts/check_no_physical_foreign_keys.py")
GATE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(GATE)


class NoPhysicalForeignKeysTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = pathlib.Path(self.directory.name)
        for path in GATE.DELIVERED_BASELINES:
            self.write(path, (ROOT / path).read_text())

    def write(self, path, content):
        destination = self.root / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(content)

    def test_unchanged_delivered_baselines_and_sources_without_foreign_keys_pass(self):
        self.assertEqual([], GATE.violations(self.root))
        self.write("backend/new-module/src/main/resources/schema.sql", "create table child(id bigint references parent(id));")
        self.assertIn("schema.sql:1", "\n".join(GATE.violations(self.root)))

    def test_delivered_baselines_reject_foreign_keys_even_when_their_checksums_match(self):
        for path in GATE.DELIVERED_BASELINES:
            with self.subTest(baseline=path):
                original = (self.root / path).read_text()
                self.write(path, original + "\ncreate table child(parent_id bigint references parent(id));\n")
                checksum = hashlib.sha256((self.root / path).read_bytes()).hexdigest()
                try:
                    with patch.dict(GATE.DELIVERED_BASELINES, {path: checksum}):
                        failures = "\n".join(GATE.violations(self.root))
                        self.assertNotIn("checksum changed", failures)
                        self.assertIn(f"{path}:", failures)
                        self.assertIn("physical foreign key declaration is forbidden", failures)
                finally:
                    self.write(path, original)

    def test_table_level_foreign_keys_and_multiline_inline_references_are_rejected(self):
        self.write("backend/new-module/src/main/resources/schema.sql", '''
            create table child(id bigint, parent_id bigint,
                FOREIGN /* note */ KEY (parent_id) REFERENCES "other"."parent" (id));
            alter table child add column another bigint REFERENCES
                parent(id);
        ''')
        failures = GATE.violations(self.root)
        self.assertTrue(any("schema.sql:3" in failure for failure in failures))
        self.assertTrue(any("schema.sql:4" in failure for failure in failures))

    def test_embedded_production_and_test_ddl_are_checked(self):
        for path in ("backend/new-module/src/main/java/Schema.java",
                     "backend/new-module/src/test/java/SchemaTest.java",
                     "backend/new-module/src/main/resources/mapper/Schema.xml"):
            self.write(path, 'execute("alter table child add constraint fk foreign key (parent_id) references parent(id)");')
        failures = "\n".join(GATE.violations(self.root))
        for file in ("Schema.java", "SchemaTest.java", "Schema.xml"):
            self.assertIn(file, failures)

    def test_inline_references_cannot_omit_the_parent_column_list_to_bypass_the_gate(self):
        self.write("backend/new-module/src/main/resources/schema.sql", '''
            create table child(parent_id bigint references parent);
            alter table child add column other_id bigint references other.parent on delete cascade;
        ''')
        failures = GATE.violations(self.root)
        self.assertTrue(any("schema.sql:2" in failure for failure in failures))
        self.assertTrue(any("schema.sql:3" in failure for failure in failures))

    def test_inline_references_are_rejected_before_any_further_column_constraint(self):
        for following in ("NOT NULL", "UNIQUE", "CHECK (parent_id > 0)", "PRIMARY KEY",
                          "CONSTRAINT required_parent NOT NULL", "NOT DEFERRABLE", "DEFAULT 1"):
            with self.subTest(following=following):
                self.write("backend/new-module/src/main/resources/schema.sql",
                           f"create table child(parent_id bigint REFERENCES parent {following});")
                self.assertTrue(GATE.violations(self.root))

    def test_embedded_inline_reference_without_parent_columns_is_rejected(self):
        self.write("backend/new-module/src/main/java/Schema.java",
                   'execute("create table child(parent_id bigint REFERENCES parent NOT NULL)");')
        self.assertIn("Schema.java:1", "\n".join(GATE.violations(self.root)))

    def test_delivered_baseline_changes_or_missing_files_fail_even_without_foreign_keys(self):
        paths = list(GATE.DELIVERED_BASELINES)
        self.write(paths[0], (self.root / paths[0]).read_text() + "\n-- changed\n")
        (self.root / paths[1]).unlink()
        failures = "\n".join(GATE.violations(self.root))
        self.assertIn("delivered baseline checksum changed", failures)
        self.assertIn("delivered baseline missing", failures)

    def test_comments_are_ignored_but_dynamic_ddl_literals_are_checked(self):
        self.write("backend/new-module/src/main/resources/schema.sql", '''
            -- foreign key (old_id) references old_table(id)
            /* references old_table(id) */
            do $$ begin execute 'alter table child add constraint fk foreign key (parent_id) references parent(id)'; end $$;
        ''')
        failures = GATE.violations(self.root)
        self.assertTrue(failures)
        self.assertTrue(all("schema.sql:4" in failure for failure in failures))

    def test_sql_messages_and_data_strings_are_ignored_but_dynamic_ddl_is_checked(self):
        self.write("backend/new-module/src/main/resources/schema.sql", """
            do $$ begin raise exception 'Installation material references attachment'; end $$;
            comment on table child is 'Installation material references native file';
            insert into messages(value) values ('A legacy foreign key (parent_id) references parent(id) was removed');
            do $$ begin execute 'select 1'; raise exception 'Installation material references attachment'; end $$;
            do $$ begin execute 'select $1' using 'Installation material references attachment'; end $$;
            insert into messages(value) values ('The execute statement references attachment');
        """)
        self.assertEqual([], GATE.violations(self.root))
        for ddl in (
                "alter table child add column parent_id bigint references parent",
                "set search_path to public; alter table child add column parent_id bigint references parent",
                "/* dynamic migration */ alter table child add column parent_id bigint references parent"):
            with self.subTest(ddl=ddl):
                self.write("backend/new-module/src/main/resources/schema.sql",
                           f"\ndo $$ begin execute '{ddl}'; end $$;\n")
                self.assertIn("schema.sql:2: physical foreign key declaration is forbidden",
                              "\n".join(GATE.violations(self.root)))

    def test_dynamic_ddl_keeps_column_fragments_across_concatenation_and_format(self):
        for expression in (
                "'alter table child add column ' || 'parent_id bigint references parent(id)'",
                "format('alter table %I add column %s', 'child', 'parent_id bigint references parent')",
                "'alter table ' || quote_ident('child') || ' add column parent_id bigint references parent'"):
            with self.subTest(expression=expression):
                self.write("backend/new-module/src/main/resources/schema.sql",
                           f"\ndo $$ begin execute {expression}; end $$;\n")
                self.assertIn("schema.sql:2: physical foreign key declaration is forbidden",
                              "\n".join(GATE.violations(self.root)))

        for assignment in (
                "ddl := 'alter table child add column ' || 'parent_id bigint references parent(id)';",
                "ddl := 'alter table child add column '; ddl := ddl || 'parent_id bigint references parent(id)';"):
            with self.subTest(assignment=assignment):
                self.write("backend/new-module/src/main/resources/schema.sql", f"""
                    do $$ declare ddl text; begin
                        {assignment}
                        execute ddl;
                    end $$;
                """)
                self.assertIn("schema.sql:3: physical foreign key declaration is forbidden",
                              "\n".join(GATE.violations(self.root)))

    def test_build_outputs_and_non_ddl_reference_prose_do_not_fail(self):
        self.write("backend/new-module/target/schema.sql", "create table child(id bigint references parent(id));")
        self.write("backend/new-module/src/main/java/References.java", '''
            // references method(value) in a comment
            /** A FOREIGN KEY (legacy_id) used to connect these records. */
            class References {
                String message = "References must belong to the same App";
                String required = "global references must not be null";
            }
        ''')
        self.assertEqual([], GATE.violations(self.root))

    def test_git_ignored_local_sql_is_skipped_but_untracked_source_is_checked(self):
        subprocess.run(["git", "init", "--quiet", str(self.root)], check=True, capture_output=True)
        self.write(".gitignore", ".superpowers/\nlocal-generated/\n")
        ddl = "create table child(id bigint references parent(id));"
        self.write(".superpowers/sdd/old-plan/migration-with-locks.sql", ddl)
        self.write("local-generated/schema.sql", ddl)
        self.assertEqual([], GATE.violations(self.root))

        self.write("backend/new-module/src/main/resources/schema.sql", ddl)
        self.write("backend/new-module/src/test/resources/fixture.sql", ddl)
        failures = "\n".join(GATE.violations(self.root))
        self.assertIn("src/main/resources/schema.sql:1", failures)
        self.assertIn("src/test/resources/fixture.sql:1", failures)
        self.assertNotIn(".superpowers/", failures)
        self.assertNotIn("local-generated/", failures)

    def test_git_tracked_sql_remains_checked_when_a_later_ignore_rule_matches_it(self):
        subprocess.run(["git", "init", "--quiet", str(self.root)], check=True, capture_output=True)
        self.write("backend/new-module/src/main/resources/schema.sql",
                   "create table child(id bigint references parent(id));")
        subprocess.run(["git", "-C", str(self.root), "add", "backend"], check=True, capture_output=True)
        self.write(".gitignore", "backend/\n")
        self.assertIn("src/main/resources/schema.sql:1", "\n".join(GATE.violations(self.root)))

    def test_non_git_directory_still_scans_sql_even_if_it_contains_an_ignore_file(self):
        self.write(".gitignore", "scratch/\n")
        self.write("scratch/schema.sql", "create table child(id bigint references parent(id));")
        self.assertIn("scratch/schema.sql:1", "\n".join(GATE.violations(self.root)))

    def test_current_repository_obeys_the_gate(self):
        self.assertEqual([], GATE.violations(ROOT))


if __name__ == "__main__":
    unittest.main()
