package io.saasforge.sandbox.application;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRecord;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxConnectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessCloseInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInspectRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessResizeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessSignalRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;
import io.saasforge.sandbox.provider.SandboxTraceParent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

final class SandboxApplicationTestFixtures {

    static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    static final SandboxActorRef ACTOR = SandboxActorRef.sysUser(99L);

    private SandboxApplicationTestFixtures() {
    }

    static GatewayFixture gatewayFixture() {
        GatewayFixture fixture = new GatewayFixture();
        fixture.seedMetadata();
        return fixture;
    }

    static CreateSandboxCommand createCommand(SandboxRuntimeScope scope) {
        return new CreateSandboxCommand(
                scope,
                ACTOR,
                "ORDER",
                "order-1001",
                "node-java",
                1,
                "default-runtime",
                1,
                "default-route",
                1,
                "create-order-1001"
        );
    }

    static SandboxInstance runningInstance() {
        return statusInstance(SandboxInstanceStatus.RUNNING, "provider-sandbox-old");
    }

    static SandboxInstance statusInstance(SandboxInstanceStatus status, String providerInstanceReference) {
        return SandboxInstance.reconstitute(
                7001L,
                SCOPE,
                "ORDER",
                "order-1001",
                "node-java",
                1,
                digest('a'),
                "default-runtime",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                "{\"safe\":\"route\"}",
                "application/json",
                "binding-cipher",
                digest('d'),
                NOW.plusSeconds(1),
                "scope-tag-1",
                providerInstanceReference,
                providerInstanceReference == null ? null : digest('p'),
                "application/json",
                digest('s'),
                "session-cipher",
                2L,
                status,
                5L,
                NOW.plusSeconds(3600),
                NOW,
                NOW
        );
    }

    static SandboxInstance unpreparedRequestedInstance() {
        return SandboxInstance.requested(
                7001L,
                SCOPE,
                "ORDER",
                "order-1001",
                "node-java",
                1,
                digest('a'),
                "default-runtime",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                "{\"safe\":\"route\"}",
                NOW.plusSeconds(3600),
                NOW
        );
    }

    static SandboxOperation inFlightOperation(SandboxOperationType type) {
        SandboxOperation operation = SandboxOperation.pending(
                9001L,
                SCOPE,
                7001L,
                type,
                digest('q'),
                "operation-idem-" + type.name().toLowerCase(),
                NOW
        );
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("SYS_USER", 101L, null, "TEST_REQUEST"));
        operation.markInFlight(NOW.plusSeconds(1), operation.fencingToken());
        return operation;
    }

    static SandboxOperation unknownOperation(SandboxOperationType type) {
        return SandboxOperation.reconstitute(
                9001L,
                SCOPE,
                7001L,
                type,
                digest('q'),
                "operation-idem-" + type.name().toLowerCase(),
                SandboxOperationStatus.UNKNOWN,
                new SandboxError("SANDBOX_ACCEPTANCE_UNKNOWN", SandboxErrorCategory.ACCEPTANCE_UNKNOWN, "unknown", true),
                2L,
                NOW,
                NOW.plusSeconds(2)
        );
    }

    static SandboxProviderRequestContext providerContext(SandboxInstance instance) {
        return new SandboxProviderRequestContext(
                instance.scope(),
                new io.saasforge.sandbox.provider.SandboxProviderOperationIdentity(
                        9001L,
                        SandboxOperationType.PORT_EXPOSE,
                        instance.id(),
                        "operation-idem-port-expose",
                        digest('q')
                ),
                instance.templateDigest(),
                instance.profileDigest(),
                preparedBinding(instance.providerBindingDigest(), instance.providerScopeTag().orElseThrow()),
                effectRecorder(),
                Optional.of(sessionMaterial("current-session", 's')),
                Optional.of(new SandboxTraceParent("00-00000000000000000000000000000001-0000000000000001-01")),
                "lease-dispatch-1",
                instance.fencingToken(),
                NOW,
                NOW.plusSeconds(30)
        );
    }

    static SandboxProviderEffectRecorder effectRecorder() {
        return new SandboxProviderEffectRecorder() {
            private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

            @Override
            public SandboxProviderEffectState current() {
                return state;
            }

            @Override
            public SandboxProviderEffectState advance(
                    long expectedVersion,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                    String providerReferenceDigest
            ) {
                if (state.version() != expectedVersion) {
                    throw new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException(
                            "stale provider effect version"
                    );
                }
                state = state.advance(nextPhase, providerReferenceDigest);
                return state;
            }
        };
    }

    static SandboxProviderOperationCompletion completion(
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxProviderOperationResult result
    ) {
        return new SandboxProviderOperationCompletion(
                instance.scope(),
                instance.providerCode(),
                instance.providerBindingDigest(),
                instance.id(),
                operation.id(),
                operation.operationType(),
                operation.canonicalRequestDigest(),
                instance.fencingToken(),
                result,
                NOW.plusSeconds(2),
                false
        );
    }

    static SandboxProviderOperationResult.Completed completedWithSession(String canonicalMaterial, char digestChar) {
        return new SandboxProviderOperationResult.Completed(
                instancePayload("provider-sandbox-old"),
                receipt("receipt-" + digestChar),
                new SandboxProviderSessionUpdate.Replace(sessionMaterial(canonicalMaterial, digestChar))
        );
    }

    static SandboxProviderOperationResult.Completed completedCreateWithDynamicTokens() {
        return new SandboxProviderOperationResult.Completed(
                instancePayload("provider-sandbox-old"),
                receipt("receipt-create"),
                new SandboxProviderSessionUpdate.Replace(sessionMaterial("envd-token traffic-token", 't'))
        );
    }

    static SandboxProviderOperationResult.Completed completedReplacementRestore(String providerReference) {
        return new SandboxProviderOperationResult.Completed(
                instancePayload(providerReference),
                receipt("receipt-restore"),
                new SandboxProviderSessionUpdate.Unchanged()
        );
    }

    static SandboxProviderInstanceView instancePayload(String providerReference) {
        return new SandboxProviderInstanceView(
                7001L,
                new SandboxProviderInstanceReference(providerReference),
                "scope-tag-1",
                SandboxInstanceStatus.RUNNING
        );
    }

    static SandboxProviderReceipt receipt(String id) {
        return new SandboxProviderReceipt(id, NOW.plusSeconds(2));
    }

    static SandboxPreparedProviderBinding preparedBinding(String digest, String scopeTag) {
        return new SandboxPreparedProviderBinding(
                "fake-sandbox",
                "v1",
                "application/json",
                "{\"endpointRef\":\"secret:provider\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                digest,
                scopeTag
        , java.util.Set.of());
    }

    static SandboxProviderSessionMaterial sessionMaterial(String canonicalMaterial, char digestChar) {
        return new SandboxProviderSessionMaterial(
                "application/json",
                canonicalMaterial.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                digest(digestChar)
        , java.util.Set.of());
    }

    static SandboxProtectedProviderBinding protectedBinding(String digest) {
        return new SandboxProtectedProviderBinding("cipher-" + digest.charAt(7), digest('c'), digest);
    }

    static SandboxProtectedProviderSession protectedSession(String digest, long fence) {
        return new SandboxProtectedProviderSession("session-cipher", digest('d'), "application/json", digest, fence);
    }

    static List<SandboxOperationCommand> allBaselineOperationCommands(SandboxRuntimeScope scope) {
        List<SandboxOperationCommand> commands = new ArrayList<>();
        commands.add(operation(scope, SandboxOperationType.SANDBOX_INSPECT,
                new SandboxInspectProviderRequest(instanceRef())));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_CONNECT,
                new SandboxConnectProviderRequest(instanceRef())));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_RENEW,
                new SandboxRenewProviderRequest(instanceRef(), NOW.plusSeconds(3600))));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_PAUSE,
                new SandboxPauseProviderRequest(instanceRef())));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_RESUME,
                new SandboxResumeProviderRequest(instanceRef(), Optional.empty())));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_KILL,
                new SandboxKillProviderRequest(instanceRef())));
        commands.add(operation(scope, SandboxOperationType.SANDBOX_LIST, listRequest()));
        commands.add(operation(scope, SandboxOperationType.PROCESS_START, processStartRequest()));
        commands.add(operation(scope, SandboxOperationType.PROCESS_LIST,
                new SandboxProcessListRequest(instanceRef(), 10)));
        commands.add(operation(scope, SandboxOperationType.PROCESS_INSPECT,
                new SandboxProcessInspectRequest(instanceRef(), 8001L, processRef())));
        commands.add(operation(scope, SandboxOperationType.PROCESS_ATTACH,
                new SandboxProcessAttachRequest(instanceRef(), 8001L, processRef())));
        commands.add(operation(scope, SandboxOperationType.PROCESS_INPUT,
                new SandboxProcessInputRequest(
                        instanceRef(), 8001L, processRef(), new byte[]{1, 2}, 0L, digest('i'), false, false)));
        commands.add(operation(scope, SandboxOperationType.PROCESS_CLOSE_INPUT,
                new SandboxProcessCloseInputRequest(instanceRef(), 8001L, processRef())));
        commands.add(operation(scope, SandboxOperationType.PROCESS_SIGNAL,
                new SandboxProcessSignalRequest(instanceRef(), 8001L, processRef(), "TERM")));
        commands.add(operation(scope, SandboxOperationType.PROCESS_RESIZE,
                new SandboxProcessResizeRequest(instanceRef(), 8001L, processRef(), 120, 40)));
        commands.add(operation(scope, SandboxOperationType.PROCESS_WAIT,
                new SandboxProcessWaitRequest(instanceRef(), 8001L, processRef(), Duration.ofSeconds(30))));
        commands.add(operation(scope, SandboxOperationType.PROCESS_KILL,
                new SandboxProcessKillRequest(instanceRef(), 8001L, processRef())));
        commands.add(operation(scope, SandboxOperationType.FILE_STAT,
                new SandboxFileStatRequest(instanceRef(), path("README.md"))));
        commands.add(operation(scope, SandboxOperationType.FILE_READ,
                new SandboxFileReadRequest(instanceRef(), path("README.md"), 0, 4096)));
        commands.add(operation(scope, SandboxOperationType.FILE_WRITE, fileWriteRequest()));
        commands.add(operation(scope, SandboxOperationType.FILE_LIST,
                new SandboxFileListRequest(instanceRef(), path("workspace"), 10)));
        commands.add(operation(scope, SandboxOperationType.FILE_MKDIR,
                new SandboxFileMkdirRequest(instanceRef(), path("tmp"), true)));
        commands.add(operation(scope, SandboxOperationType.FILE_MOVE,
                new SandboxFileMoveRequest(instanceRef(), path("a.txt"), path("b.txt"), true)));
        commands.add(operation(scope, SandboxOperationType.FILE_REMOVE,
                new SandboxFileRemoveRequest(instanceRef(), path("b.txt"), false)));
        commands.add(operation(scope, SandboxOperationType.FILE_WATCH,
                new SandboxFileWatchRequest(
                        instanceRef(),
                        path("src"),
                        true,
                        SandboxProviderRequests.SandboxFileWatchAction.CREATE,
                        Optional.empty(),
                        0,
                        Duration.ZERO)));
        commands.add(operation(scope, SandboxOperationType.PORT_EXPOSE,
                new SandboxPortExposeRequest(target(), policy())));
        commands.add(operation(scope, SandboxOperationType.PORT_RESOLVE,
                new SandboxPortResolveRequest(new SandboxPortLeaseReference("lease-1"))));
        commands.add(operation(scope, SandboxOperationType.PORT_REQUEST,
                new io.saasforge.sandbox.provider.SandboxPortHttpRequest(new SandboxPortLeaseReference("lease-1"),
                        "GET", "/health", Map.of(), new byte[0], 4096)));
        commands.add(operation(scope, SandboxOperationType.PORT_REVOKE,
                new SandboxPortRevokeRequest(new SandboxPortLeaseReference("lease-1"))));
        commands.add(operation(scope, SandboxOperationType.SNAPSHOT_CREATE,
                new SandboxSnapshotCreateRequest(instanceRef(), new SandboxSnapshotRequest(false, "before-install"))));
        commands.add(operation(scope, SandboxOperationType.SNAPSHOT_RESTORE,
                new SandboxSnapshotRestoreRequest(instanceRef(), snapshotRef(), true)));
        commands.add(operation(scope, SandboxOperationType.USAGE_READ,
                new SandboxUsageReadRequest(instanceRef())));
        return commands;
    }

    static SandboxOperationCommand mismatchedCommand(SandboxRuntimeScope scope) {
        return new SandboxOperationCommand(
                scope,
                ACTOR,
                7001L,
                SandboxOperationType.PROCESS_START,
                fileWriteRequest(),
                "mismatch"
        );
    }

    static SandboxProviderPortTarget target() {
        return new SandboxProviderPortTarget(instanceRef(), 8080, "http");
    }

    static SandboxPortPolicy policy() {
        return new SandboxPortPolicy(false, 3600);
    }

    static String digest(char character) {
        char normalized = Character.forDigit(Math.floorMod(character, 16), 16);
        return "sha256:" + String.valueOf(normalized).repeat(64);
    }

    private static SandboxOperationCommand operation(
            SandboxRuntimeScope scope,
            SandboxOperationType type,
            SandboxProviderRequest request
    ) {
        return new SandboxOperationCommand(scope, ACTOR, 7001L, type, request, "idem-" + type.name().toLowerCase());
    }

    private static SandboxProviderListRequest listRequest() {
        return new SandboxProviderListRequest(List.of(new SandboxProviderInstanceSelector(
                7001L,
                Optional.of(instanceRef()),
                "scope-tag-1",
                Optional.empty()
        )));
    }

    private static SandboxProcessStartRequest processStartRequest() {
        return new SandboxProcessStartRequest(
                instanceRef(),
                8001L,
                "node",
                List.of("server.js"),
                path("workspace"),
                Map.of("NODE_ENV", "test"),
                new SandboxProcessLimits(1, 256 * 1024 * 1024L, 4096L, Duration.ofSeconds(60)),
                false
        );
    }

    private static SandboxFileWriteRequest fileWriteRequest() {
        return new SandboxFileWriteRequest(instanceRef(), path("out.txt"), new byte[]{1, 2, 3}, 0, digest('w'), true, digest('x'));
    }

    private static SandboxProviderInstanceReference instanceRef() {
        return new SandboxProviderInstanceReference("provider-sandbox-old");
    }

    private static SandboxProviderProcessReference processRef() {
        return new SandboxProviderProcessReference("provider-process-1");
    }

    private static SandboxProviderSnapshotReference snapshotRef() {
        return new SandboxProviderSnapshotReference("provider-snapshot-1");
    }

    private static SandboxWorkspacePath path(String value) {
        return new SandboxWorkspacePath(value);
    }

    static final class GatewayFixture {

        final AtomicLong ids = new AtomicLong(7000L);
        final InMemoryTemplateRepository templates = new InMemoryTemplateRepository();
        final InMemoryProfileRepository profiles = new InMemoryProfileRepository();
        final InMemoryRouteRepository routes = new InMemoryRouteRepository();
        final InMemoryInstanceRepository instances = new InMemoryInstanceRepository();
        final InMemoryProcessRepository processes = new InMemoryProcessRepository();
        final InMemoryOperationRepository operations = new InMemoryOperationRepository();
        final InMemoryOperationResultRepository operationResults = new InMemoryOperationResultRepository();
        final InMemoryEventRepository events = new InMemoryEventRepository();
        final InMemoryPortLeaseRepository portLeases = new InMemoryPortLeaseRepository();
        final RecordingSandboxAsyncJobSubmitter jobs = new RecordingSandboxAsyncJobSubmitter();
        final RecordingSessionProtector sessionProtector = new RecordingSessionProtector();
        final RecordingBindingProtector bindingProtector = new RecordingBindingProtector();
        final List<io.saasforge.usage.UsageRecord> usage = new ArrayList<>();

        SandboxGateway gateway() {
            return gateway(CLOCK);
        }

        SandboxGateway gateway(Clock clock) {
            Supplier<Long> idSupplier = ids::incrementAndGet;
            SandboxOperationFactory operationFactory = new SandboxOperationFactory(idSupplier, new tools.jackson.databind.json.JsonMapper(), clock);
            SandboxQueryService queryService = queryService();
            return new DefaultSandboxGateway(
                    new SandboxRouteResolver(templates, profiles, routes),
                    operationFactory,
                    instances,
                    processes,
                    operations,
                    events,
                    queryService,
                    jobs,
                    clock
            );
        }

        SandboxQueryService queryService() {
            return new SandboxQueryService(
                    instances,
                    operationResults,
                    new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper())
            );
        }

        SandboxProviderBindingPreparationService bindingPreparationService(TestSandboxProvider provider) {
            return new SandboxProviderBindingPreparationService(
                    instances,
                    operations,
                    SandboxProviderRegistry.from(List.of(provider.binding())),
                    bindingProtector,
                    CLOCK
            );
        }

        SandboxOperationAcceptanceService acceptanceService() {
            return new SandboxOperationAcceptanceService(
                    instances,
                    processes,
                    operations,
                    operationResults,
                    events,
                    portLeases,
                    sessionProtector,
                    new SandboxOperationResultCodec(new tools.jackson.databind.json.JsonMapper()),
                    ids::incrementAndGet,
                    CLOCK,
                    new io.saasforge.sandbox.adapter.metrics.NoopSandboxMetrics(),
                    new RecordingUsageRecorder(usage)
            );
        }

        DefaultSandboxPortLeaseAuthority portLeaseAuthority() {
            return new DefaultSandboxPortLeaseAuthority(
                    instances,
                    portLeases,
                    ids::incrementAndGet,
                    Duration.ofMinutes(10),
                    CLOCK,
                    io.saasforge.sandbox.adapter.crypto.TestSandboxProtectorFactory.targets()
            );
        }

        void seedMetadata() {
            templates.insert(new SandboxTemplate(1001L, new SandboxAppMetadataScope(SCOPE.sourceAppId()),
                    "node-java", 1, digest('a'),
                    "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"NODE\"}", true, NOW));
            profiles.insert(new SandboxProfile(1002L, new SandboxAppMetadataScope(SCOPE.sourceAppId()),
                    "default-runtime", 1, digest('b'), Duration.ofHours(1), true, true, true, NOW));
            routes.insert(new SandboxProviderRoute(1003L, new SandboxAppMetadataScope(SCOPE.sourceAppId()),
                    "default-route", 1, new SandboxAppMetadataScope(SCOPE.sourceAppId()), "node-java", 1,
                    digest('a'), "fake-sandbox", "v1", digest('c'), "{\"safe\":\"route\"}", true, NOW));
        }
    }

    static final class RecordingSandboxAsyncJobSubmitter implements SandboxAsyncJobSubmitter {

        final List<SandboxAsyncJobSubmission> submissions = new ArrayList<>();

        @Override
        public void submit(SandboxAsyncJobSubmission submission) {
            submissions.add(Objects.requireNonNull(submission, "submission must not be null"));
        }
    }

    static final class RecordingBindingProtector implements SandboxProviderBindingProtector {

        int protectCalls;

        @Override
        public SandboxProtectedProviderBinding protect(
                SandboxRuntimeScope scope,
                Long sandboxId,
                String providerRouteDigest,
                SandboxPreparedProviderBinding preparedBinding
        ) {
            protectCalls++;
            return new SandboxProtectedProviderBinding(
                    "binding-cipher",
                    providerRouteDigest,
                    preparedBinding.digest()
            );
        }

        @Override
        public void use(
                SandboxRuntimeScope scope,
                Long sandboxId,
                String expectedDigest,
                SandboxProtectedProviderBinding protectedBinding,
                java.util.function.Consumer<SandboxPreparedProviderBinding> action
        ) {
            action.accept(preparedBinding(expectedDigest, "scope-tag-1"));
        }
    }

    static final class RecordingSessionProtector implements SandboxProviderSessionProtector {

        final List<SandboxProviderSessionMaterial> protectedMaterials = new ArrayList<>();

        @Override
        public SandboxProtectedProviderSession protect(
                SandboxRuntimeScope scope,
                Long sandboxId,
                String preparedBindingDigest,
                long fencingToken,
                SandboxProviderSessionMaterial material
        ) {
            protectedMaterials.add(material);
            return new SandboxProtectedProviderSession(
                    "session-cipher-" + material.digest().charAt(7),
                    preparedBindingDigest,
                    material.format(),
                    material.digest(),
                    fencingToken
            );
        }

        @Override
        public void use(
                SandboxRuntimeScope scope,
                Long sandboxId,
                String expectedBindingDigest,
                long expectedFence,
                SandboxProtectedProviderSession protectedSession,
                java.util.function.Consumer<SandboxProviderSessionMaterial> action
        ) {
            action.accept(sessionMaterial("resolved-session", protectedSession.sessionDigest().charAt(7)));
        }
    }

    static final class TestSandboxProvider implements SandboxProvider, SandboxLifecycleProvider, SandboxProcessProvider,
            SandboxFilesystemProvider, SandboxNetworkProvider, SandboxSnapshotProvider {

        private final SandboxProviderBinding binding;
        private final SandboxPreparedProviderBinding preparedBinding;
        int prepareCalls;
        int createCalls;
        int reconcileCreateCalls;
        int lifecycleListCalls;
        private boolean failNextCreateAfterControlPlaneConfirmation;
        private boolean throwCreateFailure;

        TestSandboxProvider(SandboxPreparedProviderBinding preparedBinding) {
            this.preparedBinding = preparedBinding;
            this.binding = new SandboxProviderBinding("fake-sandbox", "v1", this, this, this, this, this, this);
        }

        SandboxProviderBinding binding() {
            return binding;
        }

        void failNextCreateAfterControlPlaneConfirmation() {
            failNextCreateAfterControlPlaneConfirmation = true;
        }

        void throwNextCreateAfterControlPlaneConfirmation() {
            failNextCreateAfterControlPlaneConfirmation = true;
            throwCreateFailure = true;
        }

        @Override
        public SandboxPreparedProviderBinding prepareCreateBinding(
                io.saasforge.sandbox.provider.SandboxProviderPreparationContext context,
                SandboxCreateProviderRequest request
        ) {
            prepareCalls++;
            return preparedBinding;
        }

        @Override
        public String providerCode() {
            return "fake-sandbox";
        }

        @Override
        public String protocolVersion() {
            return "v1";
        }

        @Override
        public SandboxProviderConformanceDeclaration conformanceDeclaration() {
            return SandboxProviderConformanceDeclaration.completeBaseline();
        }

        @Override
        public SandboxProviderHealth health(SandboxProviderRequestContext context) {
            return new SandboxProviderHealth(true, "healthy");
        }

        @Override
        public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
            createCalls++;
            if (failNextCreateAfterControlPlaneConfirmation) {
                failNextCreateAfterControlPlaneConfirmation = false;
                SandboxProviderEffectState pending = context.effectRecorder().advance(
                        context.effectRecorder().current().version(),
                        SandboxProviderEffectPhase.CONTROL_PLANE_PENDING,
                        digest('p')
                );
                context.effectRecorder().advance(
                        pending.version(),
                        SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED,
                        digest('p')
                );
                if (throwCreateFailure) {
                    throw new IllegalStateException("provider delivery interrupted after create");
                }
                return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                        "SANDBOX_CONTROL_PLANE_ACCEPTANCE_UNKNOWN",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "provider response was lost after control-plane confirmation",
                        true
                ));
            }
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult reconcileCreate(
                SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
            reconcileCreateCalls++;
            return new SandboxProviderOperationResult.Completed(
                    new SandboxProviderInstanceView(request.sandboxId(),
                            new SandboxProviderInstanceReference("provider-sandbox-old"),
                            preparedBinding.providerScopeTag(), SandboxInstanceStatus.RUNNING),
                    new SandboxProviderReceipt("original-create-receipt", CLOCK.instant()),
                    new SandboxProviderSessionUpdate.Replace(sessionMaterial("recovered-session", 'e')));
        }

        @Override
        public SandboxProviderOperationResult inspect(SandboxProviderRequestContext context, SandboxInspectProviderRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult connect(SandboxProviderRequestContext context, SandboxConnectProviderRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult renew(SandboxProviderRequestContext context, SandboxRenewProviderRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult pause(io.saasforge.sandbox.provider.SandboxProviderRequestContext context,
                                                   io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult resume(SandboxProviderRequestContext context, SandboxResumeProviderRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult kill(io.saasforge.sandbox.provider.SandboxProviderRequestContext context,
                                                  io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest request) {
            return accepted();
        }

        @Override
        public List<SandboxProviderInstanceView> list(SandboxProviderRequestContext context, SandboxProviderListRequest request) {
            lifecycleListCalls++;
            return List.of(new SandboxProviderInstanceView(
                    7001L,
                    new SandboxProviderInstanceReference("provider-sandbox-old"),
                    "scope-tag-1",
                    SandboxInstanceStatus.RUNNING,
                    request.selectors().getFirst().resourceAttempt()
            ));
        }

        @Override
        public SandboxProviderOperationResult start(SandboxProviderRequestContext context, SandboxProcessStartRequest request) {
            return accepted();
        }

        @Override
        public List<SandboxProviderProcessView> list(SandboxProviderRequestContext context, SandboxProcessListRequest request) {
            return List.of(new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING"));
        }

        @Override
        public SandboxProviderProcessView inspect(SandboxProviderRequestContext context, SandboxProcessInspectRequest request) {
            return new SandboxProviderProcessView(request.processId(), "provider-process-1", "RUNNING");
        }

        @Override
        public SandboxProcessAttachment attach(SandboxProviderRequestContext context, SandboxProcessAttachRequest request) {
            return new SandboxProcessAttachment(request.processId(), true);
        }

        @Override
        public SandboxProviderOperationResult input(SandboxProviderRequestContext context, SandboxProcessInputRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult closeInput(SandboxProviderRequestContext context, SandboxProcessCloseInputRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult signal(SandboxProviderRequestContext context, SandboxProcessSignalRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult resize(SandboxProviderRequestContext context, SandboxProcessResizeRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult waitForExit(SandboxProviderRequestContext context, SandboxProcessWaitRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxProcessKillRequest request) {
            return accepted();
        }

        @Override
        public SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request) {
            return new SandboxFileStat(request.path(), false, 1L, digest('f'));
        }

        @Override
        public SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request) {
            return new SandboxFileReadResult(new byte[]{1}, request.offset(), true, digest('r'));
        }

        @Override
        public SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request) {
            return accepted();
        }

        @Override
        public List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request) {
            return List.of(new SandboxFileEntry(request.path(), true, 0L));
        }

        @Override
        public SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request) {
            return new SandboxProviderOperationResult.Completed(
                    new SandboxFileWatch(request.path(), "watch-1", 0, true, false, List.of()),
                    receipt("watch"),
                    new SandboxProviderSessionUpdate.Unchanged()
            );
        }

        @Override
        public SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request) {
            return new SandboxProviderOperationResult.Completed(
                    new SandboxPortLeaseView("lease-1", request.port(), NOW.plusSeconds(60)),
                    receipt("port-expose"),
                    new SandboxProviderSessionUpdate.Unchanged()
            );
        }

        @Override
        public SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request) {
            return new SandboxPortLeaseView(request.leaseId(), 8080, NOW.plusSeconds(60));
        }

        @Override
        public SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request) {
            return accepted();
        }

        @Override
        public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxSnapshotCreateRequest request) {
            return new SandboxProviderOperationResult.Completed(
                    new SandboxProviderSnapshotView(3001L, "snapshot-1", digest('n')),
                    receipt("snapshot-create"),
                    new SandboxProviderSessionUpdate.Unchanged()
            );
        }

        @Override
        public SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request) {
            return accepted();
        }

        private static SandboxProviderOperationResult accepted() {
            return new SandboxProviderOperationResult.Accepted(
                    receipt("accepted"),
                    new SandboxProviderSessionUpdate.Unchanged()
            );
        }
    }

    static final class InMemoryTemplateRepository implements SandboxTemplateRepository {

        private final Map<String, SandboxTemplate> appTemplates = new HashMap<>();
        private final Map<String, SandboxTemplate> globalTemplates = new HashMap<>();

        @Override
        public Optional<SandboxTemplate> findGlobalTemplateByCodeVersion(String code, int version) {
            return Optional.ofNullable(globalTemplates.get(key(code, version)));
        }

        @Override
        public Optional<SandboxTemplate> findAppTemplateByCodeVersion(SandboxAppMetadataScope scope, String code, int version) {
            return Optional.ofNullable(appTemplates.get(scope.appId() + ":" + key(code, version)));
        }

        @Override
        public List<SandboxTemplate> listEnabledGlobalTemplates() {
            return globalTemplates.values().stream().filter(SandboxTemplate::enabled).toList();
        }

        @Override
        public List<SandboxTemplate> listEnabledAppTemplates(SandboxAppMetadataScope scope) {
            String prefix = scope.appId() + ":";
            return appTemplates.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(prefix))
                    .map(Map.Entry::getValue)
                    .filter(SandboxTemplate::enabled)
                    .toList();
        }

        @Override
        public void insert(SandboxTemplate aggregate) {
            if (aggregate.scope() instanceof SandboxAppMetadataScope appScope) {
                appTemplates.put(appScope.appId() + ":" + key(aggregate.code(), aggregate.version()), aggregate);
            } else {
                globalTemplates.put(key(aggregate.code(), aggregate.version()), aggregate);
            }
        }
    }

    static final class InMemoryProfileRepository implements SandboxProfileRepository {

        private final Map<String, SandboxProfile> appProfiles = new HashMap<>();
        private final Map<String, SandboxProfile> globalProfiles = new HashMap<>();

        @Override
        public Optional<SandboxProfile> findGlobalProfileByCodeVersion(String code, int version) {
            return Optional.ofNullable(globalProfiles.get(key(code, version)));
        }

        @Override
        public Optional<SandboxProfile> findAppProfileByCodeVersion(SandboxAppMetadataScope scope, String code, int version) {
            return Optional.ofNullable(appProfiles.get(scope.appId() + ":" + key(code, version)));
        }

        @Override
        public List<SandboxProfile> listGlobalProfiles() {
            return List.copyOf(globalProfiles.values());
        }

        @Override
        public List<SandboxProfile> listAppProfiles(SandboxAppMetadataScope scope) {
            String prefix = scope.appId() + ":";
            return appProfiles.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(prefix))
                    .map(Map.Entry::getValue)
                    .toList();
        }

        @Override
        public void insert(SandboxProfile aggregate) {
            if (aggregate.scope() instanceof SandboxAppMetadataScope appScope) {
                appProfiles.put(appScope.appId() + ":" + key(aggregate.code(), aggregate.version()), aggregate);
            } else {
                globalProfiles.put(key(aggregate.code(), aggregate.version()), aggregate);
            }
        }
    }

    static final class InMemoryRouteRepository implements SandboxProviderRouteRepository {

        private final Map<String, SandboxProviderRoute> appRoutes = new HashMap<>();
        private final Map<String, SandboxProviderRoute> globalRoutes = new HashMap<>();

        @Override
        public Optional<SandboxProviderRoute> findGlobalRouteByCodeVersion(String code, int version) {
            return Optional.ofNullable(globalRoutes.get(key(code, version)));
        }

        @Override
        public Optional<SandboxProviderRoute> findAppRouteByCodeVersion(SandboxAppMetadataScope scope, String code, int version) {
            return Optional.ofNullable(appRoutes.get(scope.appId() + ":" + key(code, version)));
        }

        @Override
        public List<SandboxProviderRoute> listEnabledGlobalRoutes() {
            return globalRoutes.values().stream().filter(SandboxProviderRoute::enabled).toList();
        }

        @Override
        public List<SandboxProviderRoute> listEnabledAppRoutes(SandboxAppMetadataScope scope) {
            String prefix = scope.appId() + ":";
            return appRoutes.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(prefix))
                    .map(Map.Entry::getValue)
                    .filter(SandboxProviderRoute::enabled)
                    .toList();
        }

        @Override
        public void insert(SandboxProviderRoute aggregate) {
            if (aggregate.scope() instanceof SandboxAppMetadataScope appScope) {
                appRoutes.put(appScope.appId() + ":" + key(aggregate.code(), aggregate.version()), aggregate);
            } else {
                globalRoutes.put(key(aggregate.code(), aggregate.version()), aggregate);
            }
        }
    }

    static final class InMemoryInstanceRepository implements SandboxInstanceRepository {

        final Map<String, SandboxCreationIdentity> creationIdentities = new HashMap<>();

        @Override
        public Map<SandboxInstanceStatus, Long> countPlatformInstances(String providerCode) {
            return instances.values().stream().filter(value -> value.providerCode().equals(providerCode))
                    .collect(java.util.stream.Collectors.groupingBy(SandboxInstance::status, java.util.stream.Collectors.counting()));
        }

        @Override
        public synchronized SandboxCreationIdentity reserveCreation(SandboxCreationIdentity request) {
            return creationIdentities.computeIfAbsent(request.scope() + ":" + request.idempotencyKey(), ignored -> request);
        }

        final Map<Long, SandboxInstance> instances = new LinkedHashMap<>();
        final Map<Long, Long> versions = new HashMap<>();
        final Map<Long, Long> fencingTokens = new HashMap<>();
        final Map<Long, Long> providerSessionVersions = new HashMap<>();
        final Map<Long, String> providerSessionDigests = new HashMap<>();
        boolean rejectNextProviderSessionUpdate;

        @Override
        public Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(instances.get(id))
                    .filter(instance -> instance.scope().equals(scope))
                    .map(instance -> {
                        instance.assignVersionNo(versions.getOrDefault(id, 0L));
                        return instance;
                    });
        }

        @Override
        public Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxInstance> findExpiredLive(Instant now, int limit) {
            return instances.values().stream()
                    .filter(instance -> instance.expiresAt().isBefore(now))
                    .filter(instance -> instance.status() == SandboxInstanceStatus.REQUESTED
                            || instance.status() == SandboxInstanceStatus.PROVISIONING
                            || instance.status() == SandboxInstanceStatus.RUNNING
                            || instance.status() == SandboxInstanceStatus.PAUSING
                            || instance.status() == SandboxInstanceStatus.PAUSED
                            || instance.status() == SandboxInstanceStatus.RESUMING)
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPage(
                SandboxRuntimeScope scope,
                SandboxInstanceStatus status,
                String providerCode,
                String ownerType,
                String ownerRef,
                Instant createdBefore,
                Long idBefore,
                int limit
        ) {
            return instances.values().stream()
                    .filter(instance -> instance.scope().equals(scope))
                    .filter(instance -> status == null || instance.status() == status)
                    .filter(instance -> providerCode == null || instance.providerCode().equals(providerCode))
                    .filter(instance -> ownerType == null || instance.ownerType().equals(ownerType))
                    .filter(instance -> ownerRef == null || instance.ownerRef().equals(ownerRef))
                    .filter(instance -> beforeCursor(instance, createdBefore, idBefore))
                    .sorted(Comparator.comparing(SandboxInstance::createdAt).reversed()
                            .thenComparing(Comparator.comparing(SandboxInstance::id).reversed()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(SandboxInstance aggregate) {
            aggregate.assignVersionNo(0L);
            instances.put(aggregate.id(), aggregate);
            versions.put(aggregate.id(), 0L);
            fencingTokens.put(aggregate.id(), aggregate.fencingToken());
            providerSessionVersions.put(aggregate.id(), aggregate.providerSessionVersion());
            providerSessionDigests.put(aggregate.id(), aggregate.providerSessionDigest().orElse(null));
        }

        @Override
        public boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo) {
            Long current = versions.get(next.id());
            if (current == null || current != expectedVersionNo) {
                return false;
            }
            instances.put(next.id(), next);
            versions.put(next.id(), expectedVersionNo + 1);
            next.assignVersionNo(expectedVersionNo + 1);
            fencingTokens.put(next.id(), next.fencingToken());
            return true;
        }

        @Override
        public boolean updateProviderSessionIfMatches(
                SandboxInstance next,
                long expectedVersionNo,
                long expectedFencingToken,
                long expectedProviderSessionVersion,
                String expectedProviderSessionDigest
        ) {
            if (rejectNextProviderSessionUpdate) {
                rejectNextProviderSessionUpdate = false;
                return false;
            }
            if (!Objects.equals(versions.get(next.id()), expectedVersionNo)
                    || !Objects.equals(fencingTokens.get(next.id()), expectedFencingToken)
                    || !Objects.equals(providerSessionVersions.get(next.id()), expectedProviderSessionVersion)
                    || !Objects.equals(providerSessionDigests.get(next.id()), expectedProviderSessionDigest)) {
                return false;
            }
            instances.put(next.id(), next);
            versions.put(next.id(), expectedVersionNo + 1);
            fencingTokens.put(next.id(), next.fencingToken());
            providerSessionVersions.put(next.id(), next.providerSessionVersion());
            providerSessionDigests.put(next.id(), next.providerSessionDigest().orElse(null));
            next.assignVersionNo(expectedVersionNo + 1);
            return true;
        }
    }

    static final class InMemoryProcessRepository implements SandboxProcessRepository {
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxProcess> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxProcessRepository.findPageBySandboxId");
        }




        final List<io.saasforge.sandbox.core.runtime.SandboxProcess> inserts = new ArrayList<>();
        final Map<Long, Long> versions = new HashMap<>();

        @Override
        public Optional<io.saasforge.sandbox.core.runtime.SandboxProcess> findById(SandboxRuntimeScope scope, Long id) {
            return inserts.stream()
                    .filter(process -> process.scope().equals(scope) && process.id().equals(id))
                    .findFirst()
                    .map(process -> {
                        process.assignVersionNo(versions.getOrDefault(id, 0L));
                        return process;
                    });
        }

        @Override
        public Optional<io.saasforge.sandbox.core.runtime.SandboxProcess> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<io.saasforge.sandbox.core.runtime.SandboxProcess> findBySandboxId(
                SandboxRuntimeScope scope,
                Long sandboxId,
                int limit
        ) {
            return inserts.stream()
                    .filter(process -> process.scope().equals(scope))
                    .filter(process -> process.sandboxId().equals(sandboxId))
                    .sorted(Comparator.comparing(io.saasforge.sandbox.core.runtime.SandboxProcess::createdAt)
                            .thenComparing(io.saasforge.sandbox.core.runtime.SandboxProcess::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(io.saasforge.sandbox.core.runtime.SandboxProcess aggregate) {
            aggregate.assignVersionNo(0L);
            inserts.add(aggregate);
            versions.put(aggregate.id(), 0L);
        }

        @Override
        public boolean updateIfVersionMatches(io.saasforge.sandbox.core.runtime.SandboxProcess next, long expectedVersionNo) {
            Long current = versions.get(next.id());
            if (current == null || current != expectedVersionNo) {
                return false;
            }
            versions.put(next.id(), expectedVersionNo + 1);
            next.assignVersionNo(expectedVersionNo + 1);
            return true;
        }
    }

    static final class InMemoryOperationRepository implements SandboxOperationRepository {
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxOperation> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findPageBySandboxId");
        }




        @Override
        public boolean existsUnresolvedByType(SandboxRuntimeScope scope, Long sandboxId, SandboxOperationType type) {
            return operations.values().stream().filter(value -> value.scope().equals(scope)
                    && value.sandboxId().equals(sandboxId) && value.operationType() == type)
                    .anyMatch(value -> List.of(SandboxOperationStatus.PENDING, SandboxOperationStatus.IN_FLIGHT,
                            SandboxOperationStatus.ACCEPTED, SandboxOperationStatus.UNKNOWN).contains(value.status())
                            || (value.status() == SandboxOperationStatus.FAILED && value.error() != null
                            && value.error().category() == SandboxErrorCategory.ACCEPTANCE_UNKNOWN));
        }

        @Override
        public boolean existsDefinitiveFailureByType(SandboxRuntimeScope scope, Long sandboxId, SandboxOperationType type) {
            return operations.values().stream().filter(value -> value.scope().equals(scope)
                    && value.sandboxId().equals(sandboxId) && value.operationType() == type)
                    .anyMatch(value -> value.status() == SandboxOperationStatus.FAILED
                            && (value.error() == null || value.error().category() != SandboxErrorCategory.ACCEPTANCE_UNKNOWN));
        }

        @Override
        public Optional<SandboxOperation> findLatestByType(SandboxRuntimeScope scope, Long sandboxId, SandboxOperationType type) {
            return operations.values().stream().filter(value -> value.scope().equals(scope)
                    && value.sandboxId().equals(sandboxId) && value.operationType() == type)
                    .max(Comparator.comparing(SandboxOperation::id));
        }

        final Map<Long, SandboxOperation> operations = new LinkedHashMap<>();
        final Map<Long, Long> versions = new HashMap<>();
        final Map<Long, String> requestJsonByOperationId = new HashMap<>();

        @Override
        public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(operations.get(id))
                    .filter(operation -> operation.scope().equals(scope))
                    .map(operation -> {
                        operation.assignVersionNo(versions.getOrDefault(id, 0L));
                        return operation;
                    });
        }

        @Override
        public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id).flatMap(operation ->
                    Optional.ofNullable(requestJsonByOperationId.get(operation.id())));
        }

        @Override
        public List<SandboxOperation> findUnknown(int limit) {
            return operations.values().stream()
                    .filter(operation -> operation.status() == SandboxOperationStatus.UNKNOWN)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String key) {
            return operations.values().stream()
                    .filter(operation -> operation.scope().equals(scope))
                    .filter(operation -> operation.sandboxId().equals(instanceId))
                    .filter(operation -> operation.idempotencyKey().equals(key))
                    .findFirst();
        }

        @Override
        public void insert(SandboxOperation aggregate, String requestJson) {
            aggregate.assignVersionNo(0L);
            operations.put(aggregate.id(), aggregate);
            versions.put(aggregate.id(), 0L);
            requestJsonByOperationId.put(aggregate.id(), requestJson);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
            Long current = versions.get(next.id());
            if (current == null || current != expectedVersionNo) {
                return false;
            }
            operations.put(next.id(), next);
            versions.put(next.id(), expectedVersionNo + 1);
            next.assignVersionNo(expectedVersionNo + 1);
            return true;
        }

        @Override
        public boolean advanceProviderEffect(
                SandboxRuntimeScope scope,
                Long operationId,
                long expectedEffectVersion,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase expectedPhase,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest,
                Instant now
        ) {
            SandboxOperation operation = operations.get(operationId);
            return operation != null
                    && operation.scope().equals(scope)
                    && operation.advanceProviderEffect(
                            expectedEffectVersion,
                            expectedPhase,
                            nextPhase,
                            providerReferenceDigest,
                            now
                    );
        }
    }

    static final class InMemoryOperationResultRepository implements SandboxOperationResultRepository {

        final Map<Long, SandboxOperationResultRecord> recordsByOperationId = new LinkedHashMap<>();

        @Override
        public void insertIfAbsent(SandboxOperationResultRecord result) {
            recordsByOperationId.putIfAbsent(result.operationId(), result);
        }

        @Override
        public Optional<SandboxOperationResultRecord> findByOperationId(SandboxRuntimeScope scope, Long operationId) {
            return Optional.ofNullable(recordsByOperationId.get(operationId))
                    .filter(result -> result.scope().equals(scope));
        }
    }

    static final class InMemoryEventRepository implements SandboxEventRepository {

        final List<SandboxEventRecord> events = new ArrayList<>();

        @Override
        public void insert(SandboxEventRecord event) {
            events.add(event);
        }

        @Override
        public Optional<SandboxEventRecord> findBySequence(SandboxRuntimeScope scope, Long sandboxId, long sequence) {
            return events.stream()
                    .filter(event -> event.scope().equals(scope))
                    .filter(event -> event.sandboxId().equals(sandboxId))
                    .filter(event -> event.sequence() == sequence)
                    .findFirst();
        }

        @Override
        public List<SandboxEventRecord> findBySandboxIdAfterSequence(
                SandboxRuntimeScope scope,
                Long sandboxId,
                long afterSequence,
                int limit
        ) {
            return events.stream()
                    .filter(event -> event.scope().equals(scope))
                    .filter(event -> event.sandboxId().equals(sandboxId))
                    .filter(event -> event.sequence() > afterSequence)
                    .sorted(Comparator.comparing(SandboxEventRecord::sequence))
                    .limit(limit)
                    .toList();
        }
    }

    static final class InMemoryPortLeaseRepository implements SandboxPortLeaseRepository {

        final Map<String, SandboxPortLeaseRecord> leases = new LinkedHashMap<>();
        final List<Long> revokedSessionVersions = new ArrayList<>();

        @Override
        public void insert(SandboxPortLeaseRecord lease) {
            leases.put(lease.leaseId(), lease);
        }

        @Override
        public Optional<SandboxPortLeaseRecord> findActiveByLeaseId(SandboxRuntimeScope scope, Long sandboxId, String leaseId) {
            return Optional.ofNullable(leases.get(leaseId))
                    .filter(lease -> lease.scope().equals(scope))
                    .filter(lease -> lease.sandboxId().equals(sandboxId))
                    .filter(lease -> lease.revokedAt() == null);
        }

        @Override
        public List<SandboxPortLeaseRecord> findActiveBySessionVersion(
                SandboxRuntimeScope scope,
                Long sandboxId,
                long providerSessionVersion
        ) {
            return leases.values().stream()
                    .filter(lease -> lease.scope().equals(scope))
                    .filter(lease -> lease.sandboxId().equals(sandboxId))
                    .filter(lease -> lease.providerSessionVersion() == providerSessionVersion)
                    .filter(lease -> lease.revokedAt() == null)
                    .toList();
        }

        @Override
        public int revokeActiveBySessionVersion(
                SandboxRuntimeScope scope,
                Long sandboxId,
                long providerSessionVersion,
                Instant revokedAt
        ) {
            revokedSessionVersions.add(providerSessionVersion);
            int count = 0;
            for (Map.Entry<String, SandboxPortLeaseRecord> entry : List.copyOf(leases.entrySet())) {
                SandboxPortLeaseRecord lease = entry.getValue();
                if (lease.scope().equals(scope)
                        && lease.sandboxId().equals(sandboxId)
                        && lease.providerSessionVersion() == providerSessionVersion
                        && lease.revokedAt() == null) {
                    leases.put(entry.getKey(), new SandboxPortLeaseRecord(
                            lease.id(),
                            lease.scope(),
                            lease.sandboxId(),
                            lease.operationId(),
                            lease.providerCode(),
                            lease.providerBindingDigest(),
                            lease.providerSessionDigest(),
                            lease.providerSessionVersion(),
                            lease.leaseId(),
                            lease.targetPayload(),
                            lease.expiresAt(),
                            revokedAt,
                            lease.createdAt(),
                            revokedAt,
                            lease.versionNo() + 1
                    ));
                    count++;
                }
            }
            return count;
        }

        @Override
        public boolean updateIfVersionMatches(SandboxPortLeaseRecord next, long expectedVersionNo) {
            leases.put(next.leaseId(), next);
            return true;
        }
    }

    private static String key(String code, int version) {
        return code + ":" + version;
    }

    private static boolean beforeCursor(SandboxInstance instance, Instant createdBefore, Long idBefore) {
        if (createdBefore == null || idBefore == null) {
            return true;
        }
        return instance.createdAt().isBefore(createdBefore)
                || (instance.createdAt().equals(createdBefore) && instance.id() < idBefore);
    }
}
