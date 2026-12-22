#!/usr/bin/env bash
set -euo pipefail

revision=fefb05ff27be1da939612fbf9faf5db62583b8ae
archive_sha256=12913c3863ef8c513e8ec5fc4f0179dd896f3b627a2dee84c9969399573f53ca
overlay="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
target="${1:-${overlay}/../dist/coze-workflow}"
cache="${SAASFORGE_COZE_BUILD_ROOT:-${XDG_CACHE_HOME:-${HOME}/.cache}/saasforge-coze-workflow}/${revision}"
mkdir -p "${cache}" "${target}"
target="$(cd "${target}" && pwd -P)"

if ! mkdir "${cache}/build.lock"; then
    echo "Coze workflow build already owns ${cache}/build.lock" >&2
    exit 1
fi
trap 'rmdir "${cache}/build.lock"' EXIT

archive="${cache}/source.tar.gz"
source="${cache}/source"
if [[ ! -f "${archive}" ]]; then
    curl --fail --location --silent --show-error --retry 2 \
        "https://codeload.github.com/coze-dev/coze-studio/tar.gz/${revision}" --output "${archive}.download"
    mv "${archive}.download" "${archive}"
fi
node --input-type=module - "${archive}" "${archive_sha256}" <<'JS'
import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';

const [archive, expected] = process.argv.slice(2);
const hash = createHash('sha256');
for await (const chunk of createReadStream(archive)) {
  hash.update(chunk);
}
if (hash.digest('hex') !== expected) {
  console.error(`Coze Studio archive SHA-256 mismatch: ${archive}`);
  process.exitCode = 1;
}
JS

mkdir -p "${source}"
# Restore the pinned inputs while retaining installed workspace dependencies.
tar -xzf "${archive}" --strip-components=1 -C "${source}"

python3 "${overlay}/overlay.py" "${source}"
(
    cd "${source}"
    rush=(npx --yes --package node@22.23.4 --package @microsoft/rush@5.147.1 -- rush)
    "${rush[@]}" install --subspace default --to @coze-studio/app
    BUILD_BRANCH=opencoze-local "${rush[@]}" build --to @coze-studio/app
)

bundle="${source}/frontend/apps/coze-studio/dist"
test -s "${bundle}/index.html"
cp "${overlay}/LICENSE-APACHE" "${overlay}/NOTICE" "${bundle}/"
node "${overlay}/publish-bundle.mjs" "${bundle}" "${target}"
echo "Coze workflow editor built at ${target}"
