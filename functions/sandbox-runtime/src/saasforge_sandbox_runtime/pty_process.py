from __future__ import annotations

from dataclasses import dataclass
import fcntl
import os
import pty
import signal as signal_module
import struct
import termios
from typing import Callable

from .security import RuntimeFailure


@dataclass
class PtyProcessHandle:
    process: object
    master_fd: int
    rows: int
    columns: int
    input_closed: bool = False

    @classmethod
    def launch(
        cls,
        launcher: Callable[..., object],
        rows: int = 24,
        columns: int = 80,
    ) -> "PtyProcessHandle":
        master_fd, slave_fd = pty.openpty()
        try:
            _resize(master_fd, rows, columns)
            process = launcher(stdin=slave_fd, stdout=slave_fd, stderr=slave_fd)
        except Exception:
            os.close(master_fd)
            raise
        finally:
            os.close(slave_fd)
        return cls(process, master_fd, rows, columns)

    def write(self, data: bytes) -> None:
        if self.input_closed:
            raise RuntimeFailure(
                "SANDBOX_PROCESS_INPUT_CLOSED",
                "sandbox PTY input is already closed",
            )
        try:
            written = os.write(self.master_fd, data)
        except BlockingIOError as exc:
            raise RuntimeFailure(
                "SANDBOX_PROCESS_INPUT_BACKPRESSURE",
                "sandbox PTY input is not currently writable",
                "ACCEPTANCE_UNKNOWN",
            ) from exc
        except OSError as exc:
            raise RuntimeFailure(
                "SANDBOX_PROCESS_INPUT_CLOSED",
                "sandbox PTY input is closed",
            ) from exc
        if written != len(data):
            raise RuntimeFailure(
                "SANDBOX_PROCESS_INPUT_PARTIAL",
                "sandbox PTY input was only partially accepted",
                "ACCEPTANCE_UNKNOWN",
            )

    def close_input(self) -> None:
        if not self.input_closed:
            # Canonical terminals interpret EOT as an EOF boundary. The master
            # remains open so final process output can still be drained.
            self.write(b"\x04")
            self.input_closed = True

    def resize(self, rows: int, columns: int) -> None:
        _resize(self.master_fd, rows, columns)
        self.rows = rows
        self.columns = columns

    def signal(self, signum: int) -> None:
        try:
            os.killpg(self.process.pid, signum)
        except ProcessLookupError:
            if self.process.poll() is None:
                raise

    def terminate(self) -> None:
        self.signal(signal_module.SIGTERM)

    def close(self) -> None:
        if self.master_fd < 0:
            return
        try:
            os.close(self.master_fd)
        except OSError:
            pass
        finally:
            self.master_fd = -1


def _resize(master_fd: int, rows: int, columns: int) -> None:
    if not 1 <= rows <= 1000 or not 1 <= columns <= 1000:
        raise RuntimeFailure(
            "SANDBOX_PROCESS_RESIZE_INVALID",
            "sandbox PTY dimensions are invalid",
        )
    fcntl.ioctl(
        master_fd,
        termios.TIOCSWINSZ,
        struct.pack("HHHH", rows, columns, 0, 0),
    )
