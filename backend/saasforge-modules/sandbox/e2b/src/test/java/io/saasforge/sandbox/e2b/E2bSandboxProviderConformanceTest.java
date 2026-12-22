package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.conformance.SandboxProviderConformanceSuite;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

class E2bSandboxProviderConformanceTest extends SandboxProviderConformanceSuite {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void passesSharedCompleteBaselineThroughE2bProviderSurface() {
        verifyCompleteBaseline();
    }

    @Override
    protected SandboxProviderBinding provider() {
        E2bSandboxProperties properties = new E2bSandboxProperties();
        E2bProviderBindingCodec bindingCodec = new E2bProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), properties);
        E2bSandboxProvider provider = new E2bSandboxProvider(
                conformanceClient(), properties, bindingCodec,
                org.mockito.Mockito.mock(io.saasforge.sandbox.port.SandboxProviderCredentialPort.class));
        return new SandboxProviderBinding(
                provider.providerCode(), provider.protocolVersion(), provider,
                provider, provider, provider, provider, provider);
    }

    private E2bSandboxClient conformanceClient() {
        return (E2bSandboxClient) Proxy.newProxyInstance(
                E2bSandboxClient.class.getClassLoader(),
                new Class<?>[]{E2bSandboxClient.class},
                (proxy, method, arguments) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return method.getName().equals("toString") ? "E2bConformanceClient" : null;
                    }
                    String requestType = arguments != null && arguments.length > 1
                            ? arguments[1].getClass().getSimpleName() : "";
                    if (arguments != null && arguments.length > 0
                            && arguments[0] instanceof SandboxProviderRequestContext context
                            && context.scope().sourceAppId() != 2L) {
                        throw new SandboxLeaseLostException("E2B binding scope does not match request scope");
                    }
                    return switch (method.getName()) {
                        case "prepareCreateBinding" -> new SandboxPreparedProviderBinding(
                                "e2b", E2bProtocolManifest.current().protocolVersion(), E2bProviderBindingCodec.FORMAT,
                                "{}".getBytes(StandardCharsets.UTF_8), DIGEST, "scope-tag-7001", java.util.Set.of());
                        case "health", "testConnection" -> new SandboxProviderHealth(true, "ready");
                        case "initialRouteSnapshot" -> "{\"controlBaseUri\":\"https://api.e2b.app\",\"apiKeyReference\":\"secret/e2b-api\",\"templateId\":\"template-v1\"}";
                        case "validateRouteConfiguration" -> null;
                        case "usage" -> completed(new SandboxProviderUsage(
                                Map.of("cpuMs", 1L), Map.of("sandboxId", "provider-instance-1")));
                        case "create" -> requestType.equals("SandboxSnapshotCreateRequest")
                                ? completed(new SandboxProviderSnapshotView(5001L, "provider-snapshot-1", DIGEST))
                                : completed(instance());
                        case "inspect" -> requestType.equals("SandboxProcessInspectRequest")
                                ? process() : completed(instance());
                        case "connect", "restore" -> completed(instance());
                        case "renew", "pause", "resume", "kill", "input", "closeInput", "signal", "resize",
                                "waitForExit", "write", "mkdir", "move", "remove", "revoke" -> accepted();
                        case "start" -> completed(process());
                        case "list" -> listResult(arguments[1]);
                        case "attach" -> new SandboxProcessAttachment(8001L, true);
                        case "stat" -> new SandboxFileStat(
                                new SandboxWorkspacePath("workspace/output.txt"), false, 5L, DIGEST);
                        case "read" -> new SandboxFileReadResult(
                                "hello".getBytes(StandardCharsets.UTF_8), 0L, true,
                                SandboxContentDigests.sha256("hello".getBytes(StandardCharsets.UTF_8)));
                        case "watch" -> completed(new SandboxFileWatch(
                                new SandboxWorkspacePath("workspace"), "watch-1", 0L, true, false, List.of()));
                        case "expose" -> completed(lease());
                        case "resolve" -> lease();
                        case "request" -> completed(new io.saasforge.sandbox.provider.SandboxPortHttpResponse(
                                200, Map.of("content-type", "text/plain"), "ok".getBytes(StandardCharsets.UTF_8)));
                        default -> throw new AssertionError("unhandled E2B conformance method " + method);
                    };
                });
    }

    private Object listResult(Object request) {
        return switch (request.getClass().getSimpleName()) {
            case "SandboxProviderListRequest" -> {
                SandboxProviderListRequest listRequest = (SandboxProviderListRequest) request;
                yield listRequest.selectors().getFirst().expectedReference().isPresent()
                        ? List.of(instance()) : List.of();
            }
            case "SandboxProcessListRequest" -> List.of(process());
            case "SandboxFileListRequest" -> List.of(new SandboxFileEntry(
                    new SandboxWorkspacePath("workspace/output.txt"), false, 5L));
            default -> throw new AssertionError("unhandled E2B list request " + request.getClass());
        };
    }

    private SandboxProviderInstanceView instance() {
        return new SandboxProviderInstanceView(
                7001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                        "provider-instance-1"),
                "scope-tag-7001",
                SandboxInstanceStatus.RUNNING);
    }

    private SandboxProviderProcessView process() {
        return new SandboxProviderProcessView(8001L, "provider-process-1", SandboxProcessStatus.RUNNING.name());
    }

    private SandboxPortLeaseView lease() {
        return new SandboxPortLeaseView("port-lease-1", 8080, NOW.plusSeconds(300));
    }

    private SandboxProviderOperationResult completed(
            io.saasforge.sandbox.provider.SandboxProviderResultPayload payload
    ) {
        return new SandboxProviderOperationResult.Completed(
                payload, new SandboxProviderReceipt("e2b-request-1", NOW),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    private SandboxProviderOperationResult accepted() {
        return new SandboxProviderOperationResult.Accepted(
                new SandboxProviderReceipt("e2b-request-1", NOW),
                new SandboxProviderSessionUpdate.Unchanged());
    }
}
