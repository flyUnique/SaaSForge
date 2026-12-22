# OpenSandbox local runtime

This deployment runs the reviewed OpenSandbox Server v0.2.2 against the local
Docker Engine. The Server is the only service that receives the Docker socket;
the SaaSForge Java process and every sandbox session remain socket-free.

Build the immutable session runtime before starting the server:

```bash
docker build -t saasforge/sandbox-runtime:session-v1 -f functions/sandbox-runtime/Dockerfile .
SAASFORGE_RUNTIME_IMAGE_DIGEST=$(docker image inspect --format '{{.Id}}' saasforge/sandbox-runtime:session-v1)
docker compose -f deploy/opensandbox/compose.yaml up -d --build
curl -fsS http://127.0.0.1:18088/health
```

The Server defaults to loopback port 18088 so the SaaSForge application can keep
port 8080. Set `OPEN_SANDBOX_PORT` to override the host port. The local Compose
deployment intentionally starts without a Server API key and supplies
`OPENSANDBOX_INSECURE_SERVER=YES`, which is safe only while the published port
remains bound to loopback.

Configure the SaaSForge route with `apiBaseUri=http://127.0.0.1:18088`,
`runtimeImageDigest` equal to the actual local `$SAASFORGE_RUNTIME_IMAGE_DIGEST`,
`runtimePort=8080`, and `authMode=NONE`. Leave `credentialRef` empty. No-auth
routes are rejected unless the Server host is `localhost`, `127.0.0.1`, or
`::1`; plain HTTP has the same loopback-only restriction.
Keep `OPEN_SANDBOX_API_KEY` unset in the SaaSForge application process in this
mode; the pinned official SDK treats that variable as a process-wide fallback.

Enable the SaaSForge integration in the ignored `config/env/.env.local`:

```dotenv
SANDBOX_ENABLED=true
SANDBOX_OPENSANDBOX_ENABLED=true
SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION=v1
SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1=<Base64 encoded 32-byte local key>
```

The keyring protects instance runtime tokens even when the local Server needs no
API key. Restart SaaSForge after changing process configuration. Publish an
explicit APP or GLOBAL Template, Profile and Provider Route through
`/api/v1/sandbox/config`; the route must bind the exact Template scope and version.
To route an Agent Tool, stage and publish a `SANDBOX` capability at
`/api/v1/agent-capabilities/versions/stage`, using `metadataScope` for its owner and
an `inputSchema.x-saasforge-sandbox` configuration whose template/profile/route
references each declare `scope`, `code` and `version`. Bind the active capability
version to the Agent Release. A Skill may depend on and instruct use of that Tool;
it does not grant execution permissions. See the
[Agent integration contract](../../docs/foundation/agent/runtime-integration.md#与-sandbox-的关系)
and the historical local validation report, which is not included in the open-source copy.

To exercise API-key authentication instead, start Compose with a non-empty
`OPEN_SANDBOX_API_KEY`, publish the route with `authMode=API_KEY`, and set
`credentialRef` to a server-side Provider credential reference resolving to the same value.
Never place the API key itself in the route snapshot.

`image-lock.json` pins reviewed third-party images. The session runtime is built
from this repository, so obtain its local image ID after each successful build.
That ID belongs to the Docker Engine used by this deployment; it is not a
published registry manifest digest. Do not reuse an ID from another source build.

Physical termination remains available after the signed runtime endpoint expires.
SaaSForge still verifies the protected session's App, tenant, logical instance and
binding digest, then terminates that exact physical instance through the control
plane. A `SANDBOX_NOT_FOUND` response with HTTP 404 also confirms absence; an
unrelated 404, authorization failure or transport error keeps the outcome unknown.
This does not recover the result of a process whose sandbox has already disappeared.

Run the opt-in real gate and stop the deployment afterwards:

```bash
OPEN_SANDBOX_REAL_TEST=true \
OPEN_SANDBOX_API_BASE_URI=http://127.0.0.1:18088 \
OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST="$SAASFORGE_RUNTIME_IMAGE_DIGEST" \
JAVA_HOME=$(/usr/libexec/java_home -v 21) \
mvn -f backend/pom.xml -pl saasforge-modules/sandbox/opensandbox -am \
  -Dtest=OpenSandboxDockerRuntimeSmokeTest -Dsurefire.failIfNoSpecifiedTests=false test

docker compose -f deploy/opensandbox/compose.yaml down
```

The same NONE-mode gate can be invoked through
`scripts/sandbox/run-provider-real-gates.sh` with the three `OPEN_SANDBOX_*`
inputs above. It fails if requested inputs are missing or an ambient
`OPEN_SANDBOX_API_KEY` would contaminate this no-auth test. Other provider gates
remain opt-in and are not implied by a passing OpenSandbox test.

Docker Runtime is intended for one trusted local developer or CI host. Use an
OpenSandbox Kubernetes secure runtime for a shared multi-tenant production host.
Disabling the Server API key does not disable SaaSForge runtime bearer tokens,
encrypted provider bindings/session material, tenant/App scope checks, leases,
or fencing. OpenSandbox recovery metadata contains only non-sensitive system IDs
and digest encodings in plain text.
