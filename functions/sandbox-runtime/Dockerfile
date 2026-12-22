FROM python:3.12-slim

# The function/OpenSandbox instance is the worker. util-linux supplies the
# audited identity/capability and rlimit launchers; no Docker client is present.
RUN apt-get update && apt-get install -y --no-install-recommends libseccomp2 passwd util-linux \
    && groupadd --gid 60000 sandbox \
    && useradd --uid 60000 --gid 60000 --no-create-home --shell /usr/sbin/nologin sandbox \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY functions/sandbox-runtime/pyproject.toml ./
COPY functions/sandbox-runtime/src ./src
COPY functions/sandbox-runtime/runtime_guard.py /usr/local/libexec/saasforge-sandbox-guard.py
COPY docs/foundation/sandbox/contracts/v1 ./contracts/v1

RUN python -m venv /opt/saasforge-runtime \
    && /opt/saasforge-runtime/bin/pip install --no-cache-dir . \
    && chmod 0555 /usr/local/libexec/saasforge-sandbox-guard.py \
    && chmod -R go-rwx /app /opt/saasforge-runtime

ENV SANDBOX_CONTRACTS_DIR=/app/contracts/v1
ENV SANDBOX_EXECUTION_BACKEND=session-instance
ENV SANDBOX_USER_UID=60000
ENV SANDBOX_USER_GID=60000

EXPOSE 8080

CMD ["/opt/saasforge-runtime/bin/saasforge-sandbox-runtime"]
