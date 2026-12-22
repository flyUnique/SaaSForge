from pathlib import Path
import re
from typing import Mapping


ENVIRONMENT_VARIABLE = "EXTERNAL_AUTOMATION_ENV"
ENV_FILE_VARIABLE = "EXTERNAL_AUTOMATION_ENV_FILE"
_VARIABLE_PATTERN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
_ENVIRONMENT_PATTERN = re.compile(r"^[A-Za-z0-9_-]+$")


class EnvFileError(RuntimeError):
    """Raised when an explicit external automation env file cannot be loaded safely."""


def load_function_environment(environ: Mapping[str, str], base_dir: Path | None = None) -> dict[str, str]:
    merged = dict(environ)
    path = _selected_env_file_path(environ, base_dir or Path.cwd())
    if path is None:
        return merged
    parsed = parse_env_file_text(path.read_text(encoding="utf-8"), source=str(path))
    for name, value in parsed.items():
        merged.setdefault(name, value)
    return merged


def parse_env_file_text(text: str, source: str = ".env") -> dict[str, str]:
    values: dict[str, str] = {}
    for line_number, raw_line in enumerate(text.splitlines(), start=1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[len("export "):].lstrip()
        if "=" not in line:
            raise EnvFileError(f"{source}:{line_number}: invalid env file line")
        name, raw_value = line.split("=", 1)
        name = name.strip()
        if not _VARIABLE_PATTERN.fullmatch(name):
            raise EnvFileError(f"{source}:{line_number}: invalid variable name")
        values[name] = _parse_value(raw_value, source, line_number)
    return values


def _selected_env_file_path(environ: Mapping[str, str], base_dir: Path) -> Path | None:
    explicit_file = environ.get(ENV_FILE_VARIABLE)
    if explicit_file:
        path = Path(explicit_file).expanduser()
        if not path.exists():
            raise EnvFileError(str(path) + " does not exist")
        if not path.is_file():
            raise EnvFileError(str(path) + " is not a file")
        return path
    environment = environ.get(ENVIRONMENT_VARIABLE, "local") or "local"
    if not _ENVIRONMENT_PATTERN.fullmatch(environment):
        raise EnvFileError(ENVIRONMENT_VARIABLE + " contains invalid characters")
    path = base_dir / "config" / "env" / (".env." + environment)
    if not path.exists():
        return None
    if not path.is_file():
        raise EnvFileError(str(path) + " is not a file")
    return path


def _parse_value(raw_value: str, source: str, line_number: int) -> str:
    value = raw_value.strip()
    if not value:
        return ""
    quote = value[0]
    if quote in {"'", '"'}:
        end_index = value.find(quote, 1)
        if end_index < 0:
            raise EnvFileError(f"{source}:{line_number}: unterminated quoted value")
        tail = value[end_index + 1:].strip()
        if tail and not tail.startswith("#"):
            raise EnvFileError(f"{source}:{line_number}: invalid characters after quoted value")
        return value[1:end_index]
    return value.split("#", 1)[0].strip()
