# E2B protocol fixtures

These fixtures are pinned to E2B commit `587c15fffb2867ff1a66e1b267834e667da304f5`.

Upgrade sequence:

1. Update the fixed E2B commit and every reviewed blob id in `E2bProtocolManifest`.
2. Re-vendor Control OpenAPI, envd OpenAPI, Process proto and Filesystem proto from the same commit.
3. Review Control field, state and error diffs, plus both proto diffs.
4. Refresh fake-wire fixtures and the manifest fixture.
5. Run the E2B protocol drift gate and provider conformance/fault suites.

Do not point production or test resources at GitHub `main`.
