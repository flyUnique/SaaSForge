#!/usr/bin/env python3
"""Reject all physical foreign keys while preserving the delivered complete Flyway migration."""
import hashlib
import os
import pathlib
import re
import subprocess
import sys

DELIVERED_BASELINES = {
    "backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql":
        "7f202e71451198dbbf28f2a6bddc3633785cdf17413fe57c1671cae9a9684bb2",
}

IGNORED_DIRECTORIES = {".git", "target", "node_modules", ".venv", "__pycache__"}
IDENTIFIER = r'(?:[a-z_][\w$]*|"(?:[^"]|"")+")'
DECLARATION = re.compile(
    rf"\bforeign\s+key\s*\(|\breferences\s+{IDENTIFIER}(?:\s*\.\s*{IDENTIFIER})*",
    re.IGNORECASE,
)
JAVA_DDL = re.compile(
    rf"\b(?:create|alter)\s+(?:(?:unlogged|temporary|temp)\s+)?table\b"
    rf"|\bforeign\s+key\s*\(|\breferences\s+{IDENTIFIER}(?:\s*\.\s*{IDENTIFIER})*\s*\("
    rf"|^\"(?:\"\")?\s*add\s+(?:column|constraint)\b",
    re.IGNORECASE,
)
# By default SQL literals remain visible, including incomplete dynamic-DDL
# fragments. Only explicit message/data contexts are excluded from DDL scanning.
ORDINARY_SQL_LITERAL_CONTEXT = re.compile(
    r"\braise\b|\bcomment\s+on\b|\binsert\s+into\b.*?\bvalues\s*\("
    r"|\bexecute\b.*?\busing\b",
    re.IGNORECASE | re.DOTALL,
)
SQL_TOKENS = re.compile(r"'(?:''|[^'])*'|\"(?:\"\"|[^\"])*\"|--[^\n]*|/\*.*?\*/", re.DOTALL)
JAVA_TOKENS = re.compile(r'""".*?"""|"(?:\\.|[^"\\])*"|//[^\n]*|/\*.*?\*/', re.DOTALL)


def masked_comment(value: str) -> str:
    return "".join("\n" if char == "\n" else " " for char in value)


def ddl_text(source: pathlib.Path) -> str:
    content = source.read_text()
    if source.suffix == ".java":
        # Inspect SQL literals and relation fragments, not ordinary Java messages
        # such as "references must not be null". Final-schema tests cover assembled DDL.
        # Preserve source positions for diagnostics.
        pieces = []
        previous = 0
        for match in JAVA_TOKENS.finditer(content):
            pieces.append(masked_comment(content[previous:match.start()]))
            token = match.group()
            pieces.append(token if token.startswith('"') and JAVA_DDL.search(token) else masked_comment(token))
            previous = match.end()
        pieces.append(masked_comment(content[previous:]))
        content = "".join(pieces)
    elif source.suffix == ".xml":
        content = re.sub(r"<!--.*?-->", lambda match: masked_comment(match.group()), content, flags=re.DOTALL)
    # Match comments across whitespace within Java text-block SQL as well.
    content = re.sub(r"/\*.*?\*/", lambda match: masked_comment(match.group()), content, flags=re.DOTALL)
    # Mask strings/comments before finding statement boundaries: a semicolon or
    # keyword inside a message or dynamic SQL literal cannot change its context.
    code = SQL_TOKENS.sub(lambda match: masked_comment(match.group()), content)

    def visible_sql_token(match):
        token = match.group()
        if token.startswith("--"):
            return masked_comment(token)
        if token.startswith("'"):
            start = code.rfind(";", 0, match.start()) + 1
            if ORDINARY_SQL_LITERAL_CONTEXT.search(code[start:match.start()]):
                return masked_comment(token)
        return token

    return SQL_TOKENS.sub(visible_sql_token, content)


def source_files(root: pathlib.Path):
    try:
        result = subprocess.run(
            ["git", "-C", str(root), "ls-files", "--cached", "--others", "--exclude-standard", "-z"],
            capture_output=True,
            check=False,
        )
    except FileNotFoundError:
        return root.rglob("*")
    if result.returncode != 0:
        # Standalone source archives and temporary non-Git fixtures still need scanning.
        return root.rglob("*")
    # Include tracked files even if an ignore rule now matches, plus every untracked
    # source eligible for commit. Local ignored scratch files are outside this gate.
    return (root / os.fsdecode(path) for path in set(result.stdout.split(b"\0")) if path)


def violations(root: pathlib.Path) -> list[str]:
    failures = []
    for relative, expected in DELIVERED_BASELINES.items():
        source = root / relative
        if not source.is_file():
            failures.append(f"{relative}: delivered baseline missing")
        elif hashlib.sha256(source.read_bytes()).hexdigest() != expected:
            failures.append(f"{relative}: delivered baseline checksum changed; update the complete migration checksum intentionally")
    for source in sorted(source_files(root)):
        relative = source.relative_to(root)
        if any(part in IGNORED_DIRECTORIES for part in relative.parts) or not source.is_file():
            continue
        if source.suffix != ".sql" and not (relative.parts[0] == "backend" and source.suffix in {".java", ".xml"}):
            continue
        content = ddl_text(source)
        for match in DECLARATION.finditer(content):
            line = content.count("\n", 0, match.start()) + 1
            failures.append(f"{relative.as_posix()}:{line}: physical foreign key declaration is forbidden")
    return failures


def main() -> int:
    failures = violations(pathlib.Path(__file__).resolve().parents[1])
    if failures:
        print("\n".join(failures), file=sys.stderr)
        return 1
    print("No physical foreign key declarations; delivered migration checksum unchanged.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
