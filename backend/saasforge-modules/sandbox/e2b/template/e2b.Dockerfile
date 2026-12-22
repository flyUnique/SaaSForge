FROM ubuntu:24.04

USER root
RUN apt-get update && apt-get install -y --no-install-recommends \
        python3 libseccomp2 util-linux ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 60000 user \
    && useradd --uid 60000 --gid 60000 --create-home --shell /bin/bash user \
    && install -d -o 60000 -g 60000 -m 0750 /workspace \
    && install -d -o root -g root -m 0755 /etc/saasforge-e2b

WORKDIR /workspace
ENV PATH=/usr/local/bin:/usr/bin:/bin
# E2B injects envd. The adapter explicitly selects root only for its packaged
# supervisor and user (UID 60000) for ordinary filesystem operations.
