package io.saasforge.sandbox.e2b;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxRecoveryMetadataCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import process.ProcessOuterClass;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class E2bApiSdkAdapterTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void confirmedFileWriteRecoveryUsesExactLocalEffectAndNeverDispatches() {
        var fixture = fixture();
        var operation = new SandboxProviderOperationIdentity(9001L, SandboxOperationType.FILE_WRITE, 7001L, "idem-9001", DIGEST);
        var request = new SandboxFileWriteRequest(new SandboxProviderInstanceReference("sandbox-remote"),
                new SandboxWorkspacePath("input.txt"), new byte[]{1}, 0, DIGEST, true, DIGEST);
        var referenceDigest = io.saasforge.sandbox.provider.SandboxContentDigests.sha256("sandbox-remote".getBytes(StandardCharsets.UTF_8));
        var recorder = new TestSandboxProviderEffectRecorder();
        recorder.advance(0, SandboxProviderEffectPhase.DATA_PLANE_PENDING, referenceDigest);

        assertThat(fixture.adapter.recoverConfirmedWrite(operation, request, recorder)).isEmpty();
        recorder.advance(1, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, referenceDigest);
        var wrongTarget = new SandboxFileWriteRequest(new SandboxProviderInstanceReference("other-sandbox"),
                request.path(), request.bytes(), request.offset(), request.chunkDigest(), true, request.wholeFileDigest());
        assertThat(fixture.adapter.recoverConfirmedWrite(operation, wrongTarget, recorder)).isEmpty();
        assertThat(recorder.current().phase()).isEqualTo(SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED);

        var completed = fixture.adapter.recoverConfirmedWrite(operation, request, recorder);
        assertThat(completed).isPresent().get().satisfies(result -> assertThat(result.receipt().receiptId()).isEqualTo("e2b-9001"));
        assertThat(recorder.current().phase()).isEqualTo(SandboxProviderEffectPhase.COMPLETE);
        assertThat(fixture.adapter.recoverConfirmedWrite(operation, request, recorder)).isEqualTo(completed);
        assertThat(recorder.current().version()).isEqualTo(3);
        verifyNoInteractions(fixture.control, fixture.process, fixture.envd, fixture.filesystem);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "request", "binding", "scope", "replacement", "exact"})
    void listRecoveryVerifiesReturnedMetadataAndExpectedPhysicalReference(String evidence) {
        var fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var attempt = new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                9001L, SandboxOperationType.SNAPSHOT_RESTORE, DIGEST);
        var observed = new HashMap<>(new SandboxRecoveryMetadataCodec().metadata(
                prepared.providerScopeTag(), "7001.9001", DIGEST, prepared.digest()));
        if (evidence.equals("missing")) observed.remove("saasforge.attempt");
        else if (!evidence.equals("exact") && !evidence.equals("replacement")) observed.put("saasforge." + evidence, "different");
        when(fixture.control.list(any(), any())).thenReturn(List.of(new E2bControlModels.E2bControlSession(
                evidence.equals("replacement") ? "replacement" : "original", "template-v1", Optional.of("e2b.dev"),
                Optional.empty(), Optional.empty(), E2bControlModels.State.RUNNING, Optional.of(NOW.plusSeconds(3600)), observed)));
        var request = new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(
                        7001L, Optional.of(new SandboxProviderInstanceReference("original")), prepared.providerScopeTag(), Optional.of(attempt))));
        var result = fixture.adapter.list(context(prepared, SandboxOperationType.SANDBOX_LIST, Optional.empty()), request);
        if (evidence.equals("exact")) {
            assertThat(result).singleElement().satisfies(view -> assertThat(view.resourceAttempt()).contains(attempt));
        } else {
            assertThat(result).isEmpty();
        }
        verify(fixture.control, never()).restoreSnapshot(any());
        verify(fixture.control, never()).kill(any(), any());
    }

    @Test
    void replacementRestoreCannotBeRecoveredFromAnUnchangedPhysicalSession() {
        var fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var original = new SandboxProviderInstanceReference("original");
        var restore = new SandboxSnapshotRestoreRequest(
                original, new SandboxProviderSnapshotReference("snapshot"), false);

        assertThat(fixture.adapter.reconcileControl(
                context(prepared, SandboxOperationType.SNAPSHOT_RESTORE, Optional.empty()), restore, NOW))
                .hasValueSatisfying(result -> assertThat(result)
                        .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class));
        verify(fixture.control, never()).restoreSnapshot(any());
        verify(fixture.control, never()).kill(any(), any());
    }

    @Test
    void createPersistsBoundOfficialSessionAndProcessUsesOnlyItsEnvdEndpoint() {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(
                7001L, DIGEST, DIGEST, Duration.ofDays(7));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        when(fixture.control.create(any())).thenReturn(new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.of("e2b.dev"),
                Optional.of("envd-secret"), Optional.of("traffic-secret"),
                E2bControlModels.State.RUNNING, Optional.of(NOW.plus(Duration.ofHours(24))),
                Map.of("saasforge.scope", prepared.providerScopeTag())));

        SandboxProviderOperationResult created = fixture.adapter.create(
                context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty()), create);

        SandboxProviderOperationResult.Completed completed = (SandboxProviderOperationResult.Completed) created;
        SandboxProviderInstanceView instance = (SandboxProviderInstanceView) completed.result();
        assertThat(instance.reference().value()).isEqualTo("sandbox-remote");
        assertThat(instance.expiresAt()).contains(NOW.plus(Duration.ofDays(7)));
        assertThat(instance.physicalExpiresAt()).contains(NOW.plus(Duration.ofHours(24)));
        SandboxProviderSessionMaterial session = ((SandboxProviderSessionUpdate.Replace) completed.sessionUpdate()).material();
        assertThat(session.toString()).doesNotContain("envd-secret", "traffic-secret");

        ProcessOuterClass.StartResponse started = ProcessOuterClass.StartResponse.newBuilder()
                .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                        .setStart(ProcessOuterClass.ProcessEvent.StartEvent.newBuilder().setPid(42)))
                .build();
        AtomicReference<Map<String, String>> environmentAtInvocation = new AtomicReference<>();
        doAnswer(invocation -> {
            environmentAtInvocation.set(Map.copyOf(invocation.getArgument(4)));
            return List.of(started);
        }).when(fixture.process).start(any(), any(), any(), any(), any(), anyBoolean(), anyInt(),
                anyInt(), any(), anyBoolean(), any());
        SandboxProcessStartRequest start = new SandboxProcessStartRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L, "python3",
                List.of("-c", "print('ok')"), new SandboxWorkspacePath("."),
                Map.of("MODE", "test"),
                new SandboxProcessLimits(1, 128 * 1024 * 1024L, 1024 * 1024L, Duration.ofMinutes(1)),
                false);

        SandboxProviderOperationResult processResult = fixture.adapter.start(
                context(prepared, SandboxOperationType.PROCESS_START, Optional.of(session)), start);

        assertThat(((SandboxProviderProcessView) ((SandboxProviderOperationResult.Completed) processResult).result())
                .providerProcessId()).isEqualTo("42");
        ArgumentCaptor<E2bConnectRpcTransport.Endpoint> endpoint =
                ArgumentCaptor.forClass(E2bConnectRpcTransport.Endpoint.class);
        verify(fixture.process).start(endpoint.capture(), eq("python3"), any(), eq("/"),
                any(), eq(false), anyInt(), anyInt(), eq("8001"), eq(true), any());
        assertThat(endpoint.getValue().baseUri().toString())
                .isEqualTo("https://49983-sandbox-remote.e2b.dev/");
        assertThat(endpoint.getValue().accessToken()).isEqualTo("envd-secret");
        assertThat(endpoint.getValue().username()).isEqualTo("root");
        assertThat(environmentAtInvocation.get()).doesNotContainKeys("TOKEN", "MODE");
        ArgumentCaptor<byte[]> configuration = ArgumentCaptor.forClass(byte[].class);
        verify(fixture.process).sendInput(any(), eq(42), configuration.capture(), eq(false), any());
        try {
            var command = new tools.jackson.databind.json.JsonMapper().readTree(configuration.getValue()).path("request");
            assertThat(command.path("environment").path("MODE").asText()).isEqualTo("test");
            assertThat(command.path("environment").has("TOKEN")).isFalse();
            assertThat(command.path("cwd").asText()).isEqualTo("/workspace");
            assertThat(command.path("limits").path("cpuCount").asInt()).isEqualTo(1);
            assertThat(command.path("limits").path("memoryBytes").asLong()).isEqualTo(128 * 1024 * 1024L);
            assertThat(command.path("limits").path("outputBytes").asLong()).isEqualTo(1024 * 1024L);
            assertThat(command.path("limits").path("wallClockTimeoutSeconds").asDouble()).isEqualTo(60d);
            assertThat(command.path("networkAllowed").asBoolean()).isFalse();
            assertThat(command.path("backgroundProcessAllowed").asBoolean()).isFalse();
        } catch (tools.jackson.core.JacksonException exception) { throw new AssertionError(exception); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = SandboxProviderEffectPhase.class, names = {
            "NOT_STARTED", "CONTROL_PLANE_PENDING", "CONTROL_PLANE_CONFIRMED", "RECONCILING", "COMPLETE"})
    void createReconciliationFindsTheExactAttemptAndDoesNotCreateADuplicate(SandboxProviderEffectPhase phase) {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(
                7001L, DIGEST, DIGEST, Duration.ofDays(7));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        E2bControlModels.E2bControlSession connected = new E2bControlModels.E2bControlSession(
                "sandbox-recovered", "template-v1", Optional.of("e2b.dev"), Optional.of("envd-secret"),
                Optional.of("traffic-secret"), E2bControlModels.State.RUNNING,
                Optional.of(NOW.plus(Duration.ofHours(24))), Map.of());
        when(fixture.control.list(any(), any())).thenAnswer(invocation -> {
            E2bControlModels.E2bBoundedSelector selector = invocation.getArgument(0);
            return List.of(new E2bControlModels.E2bControlSession("sandbox-recovered", "template-v1",
                    Optional.empty(), Optional.empty(), Optional.empty(), E2bControlModels.State.RUNNING,
                    Optional.of(NOW.plus(Duration.ofHours(23))), selector.metadata()));
        });
        when(fixture.control.connect(eq("sandbox-recovered"), any())).thenReturn(connected);
        TestSandboxProviderEffectRecorder recorder = new TestSandboxProviderEffectRecorder();
        if (phase != SandboxProviderEffectPhase.NOT_STARTED) {
            recorder.advance(0L, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING,
                    io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                            prepared.digest().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        if (phase == SandboxProviderEffectPhase.RECONCILING) {
            recorder.advance(1L, phase, recorder.current().providerReferenceDigest());
        } else if (phase != SandboxProviderEffectPhase.CONTROL_PLANE_PENDING && phase != SandboxProviderEffectPhase.NOT_STARTED) {
            recorder.advance(1L, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED,
                    io.saasforge.sandbox.provider.SandboxContentDigests.sha256("sandbox-recovered".getBytes(StandardCharsets.UTF_8)));
            if (phase == SandboxProviderEffectPhase.COMPLETE) {
                recorder.advance(2L, phase, recorder.current().providerReferenceDigest());
            }
        }

        var recoveryContext = context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty(), recorder);
        SandboxProviderOperationResult result = phase == SandboxProviderEffectPhase.NOT_STARTED
                ? fixture.adapter.reconcileCreate(recoveryContext, create) : fixture.adapter.create(recoveryContext, create);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(((SandboxProviderInstanceView) ((SandboxProviderOperationResult.Completed) result).result())
                .reference().value()).isEqualTo("sandbox-recovered");
        verify(fixture.control, never()).create(any());
        verify(fixture.control).list(any(), any());
        verify(fixture.control).connect(eq("sandbox-recovered"), any());
        E2bRuntimeAcceptanceTestSupport.assertRecoveredCreateSucceeds(prepared, result, SCOPE, NOW, DIGEST);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"snapshot-raw:default,true", "team/same-name:default,false"})
    void snapshotReadbackRequiresAnImmutableConfirmedSnapshotId(String snapshotId, boolean provable) {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var recorder = new TestSandboxProviderEffectRecorder();
        String snapshotDigest = io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                snapshotId.getBytes(StandardCharsets.UTF_8));
        recorder.advance(0, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, DIGEST);
        recorder.advance(1, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, snapshotDigest);
        recorder.advance(2, SandboxProviderEffectPhase.RECONCILING, snapshotDigest);
        when(fixture.control.findSnapshots(eq("sandbox-remote"), eq("checkpoint"), any())).thenReturn(
                List.of(new E2bControlModels.E2bSnapshot(snapshotId, Optional.of("team/checkpoint:default"))));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest(
                new SandboxProviderInstanceReference("sandbox-remote"),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRequest(false, "checkpoint"));
        var context = context(prepared, SandboxOperationType.SNAPSHOT_CREATE,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), recorder);

        assertThat(fixture.adapter.reconcileControl(context, request, NOW))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(provable
                        ? SandboxProviderOperationResult.Completed.class
                        : SandboxProviderOperationResult.AcceptanceUnknown.class));
        verify(fixture.control, never()).createSnapshot(any(), any(), any());
    }

    @Test
    void confirmedCreateRecoveryNeverConnectsToDifferentPhysicalCandidate() {
        Fixture fixture = fixture();
        var request = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofDays(1));
        var prepared = fixture.adapter.prepareCreateBinding(preparation(), request);
        var recorder = new TestSandboxProviderEffectRecorder();
        recorder.advance(0, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, prepared.digest());
        recorder.advance(1, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED,
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256("sandbox-original".getBytes(StandardCharsets.UTF_8)));
        recorder.advance(2, SandboxProviderEffectPhase.RECONCILING, recorder.current().providerReferenceDigest());
        when(fixture.control.list(any(), any())).thenAnswer(invocation -> {
            E2bControlModels.E2bBoundedSelector selector = invocation.getArgument(0);
            return List.of(new E2bControlModels.E2bControlSession("sandbox-other", "template-v1",
                    Optional.empty(), Optional.empty(), Optional.empty(), E2bControlModels.State.RUNNING,
                    Optional.of(NOW.plusSeconds(600)), selector.metadata()));
        });
        var result = fixture.adapter.reconcileCreate(
                context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty(), recorder), request);
        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(fixture.control, never()).connect(any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing", "duplicates", "wrong-metadata", "lookup-error"})
    void createRecoveryCannotTreatUnprovenLookupAsAFailedOrNewCreate(String evidence) {
        Fixture fixture = fixture();
        var request = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofDays(7));
        var prepared = fixture.adapter.prepareCreateBinding(preparation(), request);
        when(fixture.control.list(any(), any())).thenAnswer(invocation -> {
            if ("lookup-error".equals(evidence)) { throw new E2bControlPlaneException(403, false); }
            E2bControlModels.E2bBoundedSelector selector = invocation.getArgument(0);
            var remote = new E2bControlModels.E2bControlSession("sandbox-other", "template-v1",
                    Optional.empty(), Optional.empty(), Optional.empty(), E2bControlModels.State.RUNNING,
                    Optional.of(NOW.plusSeconds(300)), "wrong-metadata".equals(evidence) ? Map.of() : selector.metadata());
            return "missing".equals(evidence) ? List.of() : "duplicates".equals(evidence)
                    ? List.of(remote, remote) : List.of(remote);
        });

        var result = fixture.adapter.reconcileCreate(
                context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty()), request);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(fixture.control, never()).create(any());
        verify(fixture.control, never()).connect(any(), any());
    }

    @Test
    void renewKeepsLogicalExpirySeparateFromThePhysicalE2bTimeout() {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(
                7001L, DIGEST, DIGEST, Duration.ofDays(30));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        E2bControlModels.E2bControlSession created = new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.of("e2b.dev"), Optional.of("envd-secret"),
                Optional.of("traffic-secret"), E2bControlModels.State.RUNNING,
                Optional.of(NOW.plus(Duration.ofHours(24))), Map.of());
        when(fixture.control.create(any())).thenReturn(created);
        SandboxProviderOperationResult.Completed createResult = (SandboxProviderOperationResult.Completed)
                fixture.adapter.create(context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty()), create);
        SandboxProviderSessionMaterial session = ((SandboxProviderSessionUpdate.Replace) createResult.sessionUpdate())
                .material();
        Instant logicalExpiry = NOW.plus(Duration.ofDays(30));
        E2bControlModels.E2bControlSession renewed = new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.of("e2b.dev"), Optional.of("envd-secret"),
                Optional.of("traffic-secret"), E2bControlModels.State.RUNNING,
                Optional.of(NOW.plus(Duration.ofHours(24))), Map.of());
        when(fixture.control.renew(eq("sandbox-remote"), eq(logicalExpiry), any())).thenReturn(renewed);

        SandboxProviderOperationResult.Completed result = (SandboxProviderOperationResult.Completed) fixture.adapter.renew(
                context(prepared, SandboxOperationType.SANDBOX_RENEW, Optional.of(session)),
                new SandboxRenewProviderRequest(new SandboxProviderInstanceReference("sandbox-remote"), logicalExpiry));

        SandboxProviderInstanceView view = (SandboxProviderInstanceView) result.result();
        assertThat(view.expiresAt()).contains(logicalExpiry);
        assertThat(view.physicalExpiresAt()).contains(NOW.plus(Duration.ofHours(24)));
    }

    @Test
    void boundedFileChunkCompletesThroughActualRuntimeAcceptance() {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(
                7001L, DIGEST, DIGEST, Duration.ofHours(1));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        when(fixture.control.create(any())).thenReturn(new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.of("e2b.dev"),
                Optional.of("envd-secret"), Optional.of("traffic-secret"),
                E2bControlModels.State.RUNNING, Optional.of(NOW.plus(Duration.ofHours(1))), Map.of()));
        SandboxProviderOperationResult.Completed created = (SandboxProviderOperationResult.Completed)
                fixture.adapter.create(context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty()), create);
        SandboxProviderSessionMaterial session = ((SandboxProviderSessionUpdate.Replace) created.sessionUpdate()).material();
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(List.of(
                ProcessOuterClass.ProcessEvent.newBuilder().setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                        .setStdout(com.google.protobuf.ByteString.copyFromUtf8("{\"writtenBytes\":2}"))).build(),
                ProcessOuterClass.ProcessEvent.newBuilder().setEnd(ProcessOuterClass.ProcessEvent.EndEvent.newBuilder()
                        .setExited(true).setExitCode(0)).build()));
        byte[] chunk = "XY".getBytes(StandardCharsets.UTF_8);
        byte[] expected = "abXY".getBytes(StandardCharsets.UTF_8);
        SandboxFileWriteRequest request = new SandboxFileWriteRequest(
                new SandboxProviderInstanceReference("sandbox-remote"),
                new SandboxWorkspacePath("result.txt"),
                chunk,
                2,
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(chunk),
                true,
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(expected));

        SandboxProviderOperationResult result = fixture.adapter.write(
                context(prepared, SandboxOperationType.FILE_WRITE, Optional.of(session)), request);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        E2bRuntimeAcceptanceTestSupport.assertFileWriteSucceeds(prepared, result, SCOPE, NOW, DIGEST);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(fixture.process).run(any(), eq("python3"), any(), bytes.capture(), any());
        assertThat(new String(bytes.getValue(), StandardCharsets.UTF_8))
                .contains("\"offset\":2", "\"data\":\"WFk=\"", "\"final\":true")
                .doesNotContain("abcdef");
    }

    @Test
    void synchronousPauseAndKillReturnTypedTerminalInstances() {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        SandboxProviderSessionMaterial session = session(prepared, NOW.plusSeconds(60));
        when(fixture.control.pause(eq("sandbox-remote"), any())).thenReturn(new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.empty(), Optional.empty(), Optional.empty(),
                E2bControlModels.State.PAUSED, Optional.empty(), Map.of()));

        var paused = fixture.adapter.pause(context(prepared, SandboxOperationType.SANDBOX_PAUSE, Optional.of(session)),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest(
                        new SandboxProviderInstanceReference("sandbox-remote")));
        assertThat(paused).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                value -> assertThat(((SandboxProviderInstanceView) value.result()).status())
                        .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.PAUSED));
        var killed = fixture.adapter.kill(context(prepared, SandboxOperationType.SANDBOX_KILL, Optional.of(session)),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest(
                        new SandboxProviderInstanceReference("sandbox-remote")));
        assertThat(killed).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                value -> assertThat(((SandboxProviderInstanceView) value.result()).status())
                        .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.TERMINATED));
    }

    @Test
    void renewalCanUseControlPlaneAfterDataPlaneLeaseExpires() {
        Fixture fixture = fixture();
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofDays(2));
        SandboxPreparedProviderBinding prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        SandboxProviderSessionMaterial session = session(prepared, NOW.minusSeconds(1));
        when(fixture.control.renew(any(), any(), any())).thenReturn(new E2bControlModels.E2bControlSession(
                "sandbox-remote", "template-v1", Optional.empty(), Optional.empty(), Optional.empty(),
                E2bControlModels.State.RUNNING, Optional.of(NOW.plusSeconds(3600)), Map.of()));

        var renewed = fixture.adapter.renew(context(prepared, SandboxOperationType.SANDBOX_RENEW, Optional.of(session)),
                new SandboxRenewProviderRequest(new SandboxProviderInstanceReference("sandbox-remote"), NOW.plusSeconds(3600)));

        assertThat(renewed).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> fixture.adapter.read(
                context(prepared, SandboxOperationType.FILE_READ, Optional.of(session)),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest(
                        new SandboxProviderInstanceReference("sandbox-remote"), new SandboxWorkspacePath("a"), 0, 8))))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxLeaseLostException.class);
    }

    private static SandboxProviderSessionMaterial session(SandboxPreparedProviderBinding prepared, Instant expiry) {
        return new E2bSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()).replace(
                "sandbox-remote", "e2b.dev", "envd-secret", "traffic-secret", expiry, 1,
                prepared.digest(), SCOPE, 7001L).material();
    }

    @Test
    void attachmentReturnsRealOutputBytesWithIndependentStreamCursors() {
        Fixture fixture = fixture();
        var create = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1));
        var prepared = fixture.adapter.prepareCreateBinding(preparation(), create);
        var session = session(prepared, NOW.plusSeconds(3600));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult(
                "{\"stdout\":\"bGxv\",\"stderr\":\"cnI=\",\"nextCursor\":\"5:3\",\"eof\":false,\"truncated\":false,\"gap\":false}"));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"), "2:1", 5);
        var result = fixture.adapter.attach(context(prepared, SandboxOperationType.PROCESS_ATTACH, Optional.of(session)), request);
        assertThat(result.stdout()).isEqualTo("llo".getBytes(StandardCharsets.UTF_8));
        assertThat(result.stderr()).isEqualTo("rr".getBytes(StandardCharsets.UTF_8));
        assertThat(result.nextCursor()).isEqualTo("5:3");
        assertThat(result.eof()).isFalse();
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void staleOutputCursorReportsGapWithoutClaimingEofOrPermanentTruncation() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult(
                "{\"stdout\":\"\",\"stderr\":\"\",\"nextCursor\":\"10:0\",\"eof\":false,\"truncated\":false,\"gap\":true}"));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"), "10:0", 5);
        var result = fixture.adapter.attach(context(prepared, SandboxOperationType.PROCESS_ATTACH,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), request);
        assertThat(result.gap()).isTrue();
        assertThat(result.eof()).isFalse();
        assertThat(result.truncated()).isFalse();
        assertThat(result.nextCursor()).isEqualTo("10:0");
    }

    @Test
    void portRequestChecksLeaseAuthorityBeforeDispatch() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var lease = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference("expired-lease");
        var rejection = new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException("port lease expired");
        when(fixture.ports.resolve(any(), eq(lease))).thenThrow(rejection);
        var request = new io.saasforge.sandbox.provider.SandboxPortHttpRequest(
                lease, "GET", "/health?format=json", Map.of("accept", "application/json"), new byte[0], 1024);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fixture.adapter.request(
                context(prepared, SandboxOperationType.PORT_REQUEST, Optional.of(session(prepared, NOW.plusSeconds(3600)))),
                request)).isSameAs(rejection);
    }

    @Test
    void portResponseIsCompletedOnlyWhileLeaseStillValidAndUncertainPostsAreNotReplayed() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var lease = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference("lease-1");
        var request = new io.saasforge.sandbox.provider.SandboxPortHttpRequest(lease, "POST", "/submit?id=2",
                Map.of(), "payload".getBytes(StandardCharsets.UTF_8), 1024);
        var leaseView = new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView(
                "lease-1", 8080, NOW.plusSeconds(120));
        when(fixture.ports.resolve(any(), eq(lease))).thenReturn(leaseView);
        when(fixture.portHttp.request(any(), eq("sandbox-remote"), eq(8080), eq("traffic-secret"), eq(request), any()))
                .thenReturn(new io.saasforge.sandbox.provider.SandboxPortHttpResponse(200, Map.of(), new byte[]{1}));
        var recorder = new TestSandboxProviderEffectRecorder();
        var context = context(prepared, SandboxOperationType.PORT_REQUEST,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), recorder);
        var completed = (SandboxProviderOperationResult.Completed) fixture.adapter.request(context, request);
        assertThat(((io.saasforge.sandbox.provider.SandboxPortHttpResponse) completed.result()).body()).containsExactly(1);
        verify(fixture.ports, org.mockito.Mockito.times(2)).resolve(eq(context), eq(lease));
        verify(fixture.portHttp).request(eq(java.net.URI.create("https://8080-sandbox-remote.e2b.dev/submit?id=2")),
                eq("sandbox-remote"), eq(8080), eq("traffic-secret"), eq(request), any());

        var uncertainRecorder = new TestSandboxProviderEffectRecorder();
        uncertainRecorder.advance(0L, SandboxProviderEffectPhase.DATA_PLANE_PENDING, DIGEST);
        var pending = fixture.adapter.request(context(prepared, SandboxOperationType.PORT_REQUEST,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), uncertainRecorder), request);
        assertThat(pending).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        uncertainRecorder.advance(1L, SandboxProviderEffectPhase.RECONCILING, null);
        var uncertain = fixture.adapter.request(context(prepared, SandboxOperationType.PORT_REQUEST,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), uncertainRecorder), request);
        assertThat(uncertain).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(fixture.portHttp, org.mockito.Mockito.times(1)).request(any(), any(), anyInt(), any(), any(), any());

        when(fixture.ports.resolve(any(), eq(lease))).thenReturn(leaseView)
                .thenThrow(new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException("revoked during request"));
        var revoked = fixture.adapter.request(context(prepared, SandboxOperationType.PORT_REQUEST,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), request);
        assertThat(revoked).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
    }

    @Test
    void completedShortProcessCanBeRecoveredAfterEnvdNoLongerListsItsRunner() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var recorder = new TestSandboxProviderEffectRecorder();
        recorder.advance(0, SandboxProviderEffectPhase.DATA_PLANE_PENDING, DIGEST);
        recorder.advance(1, SandboxProviderEffectPhase.RECONCILING, null);
        when(fixture.process.list(any(), any())).thenReturn(ProcessOuterClass.ListResponse.getDefaultInstance());
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult(
                "{\"runnerPid\":42,\"status\":\"EXITED\",\"exitCode\":7}"));
        var request = new SandboxProcessStartRequest(new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                "python3", List.of("-c", "raise SystemExit(7)"), new SandboxWorkspacePath("."), Map.of(),
                new SandboxProcessLimits(1, 128 * 1024 * 1024L, 1024, Duration.ofSeconds(2)), false);
        var outcome = fixture.adapter.start(context(prepared, SandboxOperationType.PROCESS_START,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), recorder), request);
        assertThat(outcome).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        var view = (SandboxProviderProcessView) ((SandboxProviderOperationResult.Completed) outcome).result();
        assertThat(view.status()).isEqualTo("EXITED");
        assertThat(view.exitCode()).isEqualTo(7);
        verify(fixture.process, never()).start(any(), any(), any(), any(), any(), anyBoolean(), anyInt(), anyInt(), any(), anyBoolean(), any());
    }

    @Test
    void uncertainMoveIsNotReplayedAsANewMutation() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        var recorder = new TestSandboxProviderEffectRecorder();
        recorder.advance(0, SandboxProviderEffectPhase.DATA_PLANE_PENDING, DIGEST);
        recorder.advance(1, SandboxProviderEffectPhase.RECONCILING, null);
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), new SandboxWorkspacePath("source"),
                new SandboxWorkspacePath("target"), true);
        var outcome = fixture.adapter.move(context(prepared, SandboxOperationType.FILE_MOVE,
                Optional.of(session(prepared, NOW.plusSeconds(3600))), recorder), request);
        assertThat(outcome).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(fixture.filesystem, never()).move(any(), any(), any(), any());
    }

    @Test
    void processKillCompletesWithAuthoritativeExitInsteadOfAnEmptyPayload() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult("{\"ok\":true}"),
                helperResult("{\"status\":\"EXITED\",\"exitCode\":137}"));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"));
        var result = (SandboxProviderOperationResult.Completed) fixture.adapter.kill(
                context(prepared, SandboxOperationType.PROCESS_KILL, Optional.of(session(prepared, NOW.plusSeconds(3600)))), request);
        assertThat(result.result()).isInstanceOfSatisfying(SandboxProviderProcessView.class, view -> {
            assertThat(view.status()).isEqualTo("EXITED");
            assertThat(view.exitCode()).isEqualTo(137);
        });
        verify(fixture.process, never()).sendSignal(any(), anyInt(), any(), any());
    }

    @Test
    void waitingForFinishedProcessUsesDurableTerminalStateAfterNativeProcessWasRemoved() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.connect(any(), anyInt(), any())).thenThrow(
                new E2bDataPlaneException("native process record expired", 404, "not_found", false));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult(
                "{\"status\":\"EXITED\",\"exitCode\":7}"));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"),
                Duration.ofSeconds(1));
        var result = fixture.adapter.waitForExit(context(prepared, SandboxOperationType.PROCESS_WAIT,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), request);
        assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class, completed ->
                assertThat(completed.result()).isInstanceOfSatisfying(SandboxProviderProcessView.class, view -> {
                    assertThat(view.status()).isEqualTo("EXITED");
                    assertThat(view.exitCode()).isEqualTo(7);
                }));
        verify(fixture.process, never()).connect(any(), anyInt(), any());
    }

    @Test
    void stdinAndEofUseLogicalRootIpcRatherThanReusableNativeProcessPid() throws Exception {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult("{\"ok\":true}"));
        byte[] bytes = new byte[1024 * 1024];
        java.util.Arrays.fill(bytes, (byte) 42);
        var instance = new SandboxProviderInstanceReference("sandbox-remote");
        var process = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42");
        var input = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest(
                instance, 8001L, process, bytes, 0,
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(bytes), false, false);
        assertThat(fixture.adapter.input(context(prepared, SandboxOperationType.PROCESS_INPUT,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), input))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(fixture.adapter.closeInput(context(prepared, SandboxOperationType.PROCESS_CLOSE_INPUT,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessCloseInputRequest(
                        instance, 8001L, process)))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(org.mockito.Mockito.mockingDetails(fixture.process).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("run")).count()).isEqualTo(2);
        var payload = ArgumentCaptor.forClass(byte[].class);
        verify(fixture.process, org.mockito.Mockito.times(2)).run(any(), eq("python3"), any(), payload.capture(), any());
        assertThat(payload.getAllValues()).allSatisfy(packet -> assertThat(packet.length).isLessThan(2 * 1024 * 1024));
        var json = new tools.jackson.databind.json.JsonMapper();
        var first = json.readTree(payload.getAllValues().getFirst()).path("request");
        assertThat(first.path("action").asText()).isEqualTo("input");
        assertThat(first.path("processId").asText()).isEqualTo("8001");
        assertThat(first.path("runnerPid").asInt()).isEqualTo(42);
        assertThat(first.path("operationId").asText()).isEqualTo("9001");
        assertThat(first.path("deadlineEpochMillis").asLong()).isEqualTo(NOW.plusSeconds(30).toEpochMilli());
        assertThat(java.util.Base64.getDecoder().decode(first.path("dataBase64").asText())).isEqualTo(bytes);
        assertThat(json.readTree(payload.getAllValues().getLast()).path("request").path("action").asText())
                .isEqualTo("close_input");
        verify(fixture.process, never()).sendInput(any(), anyInt(), any(), anyBoolean(), any());
        verify(fixture.process, never()).closeStdin(any(), anyInt(), any());
    }

    @Test
    void staleStdinIdentityDoesNotFallBackToNativePidWhenTrustedIpcRejectsIt() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult(
                "{\"error\":\"SANDBOX_PROCESS_NOT_RUNNING\",\"acceptanceUnknown\":false}"));
        byte[] bytes = {1};
        var input = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"),
                bytes, 0, io.saasforge.sandbox.provider.SandboxContentDigests.sha256(bytes), false, false);
        assertThat(fixture.adapter.input(context(prepared, SandboxOperationType.PROCESS_INPUT,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), input))
                .isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        verify(fixture.process, never()).sendInput(any(), anyInt(), any(), anyBoolean(), any());
    }

    @Test
    void interruptSignalUsesTheTrustedControlHelper() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult("{\"ok\":true}"));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessSignalRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("42"), "INT");
        assertThat(fixture.adapter.signal(context(prepared, SandboxOperationType.PROCESS_SIGNAL,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), request))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        var body = ArgumentCaptor.forClass(byte[].class);
        verify(fixture.process).run(any(), any(), any(), body.capture(), any());
        assertThat(new String(body.getValue(), StandardCharsets.UTF_8)).contains("\"signal\":\"INT\"");
        verify(fixture.process, never()).sendSignal(any(), anyInt(), any(), any());
    }

    @Test
    void processListRetainsNineteenDigitLogicalIdsWithoutAcceptingOverflowTags() {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.list(any(), any())).thenReturn(ProcessOuterClass.ListResponse.newBuilder()
                .addProcesses(ProcessOuterClass.ProcessInfo.newBuilder().setPid(42).setTag("7000000000000000001"))
                .addProcesses(ProcessOuterClass.ProcessInfo.newBuilder().setPid(43).setTag("9999999999999999999"))
                .build());
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest(
                new SandboxProviderInstanceReference("sandbox-remote"), 10);
        var result = fixture.adapter.list(context(prepared, SandboxOperationType.PROCESS_LIST,
                Optional.of(session(prepared, NOW.plusSeconds(3600)))), request);
        assertThat(result).singleElement().satisfies(view ->
                assertThat(view.processId()).isEqualTo(7000000000000000001L));
    }

    @Test
    void filesystemMutationFlagsAreSentToBoundedUnprivilegedHelper() throws Exception {
        Fixture fixture = fixture();
        var prepared = fixture.adapter.prepareCreateBinding(preparation(),
                new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1)));
        when(fixture.process.run(any(), any(), any(), any(), any())).thenReturn(helperResult("{}"));
        var instance = new SandboxProviderInstanceReference("sandbox-remote");
        var material = Optional.of(session(prepared, NOW.plusSeconds(3600)));
        assertThat(fixture.adapter.mkdir(context(prepared, SandboxOperationType.FILE_MKDIR, material),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest(
                        instance, new SandboxWorkspacePath("nested/child"), false)))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(fixture.adapter.move(context(prepared, SandboxOperationType.FILE_MOVE, material),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest(
                        instance, new SandboxWorkspacePath("source"), new SandboxWorkspacePath("target"), false)))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(fixture.adapter.remove(context(prepared, SandboxOperationType.FILE_REMOVE, material),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest(
                        instance, new SandboxWorkspacePath("directory"), false)))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        var payload = ArgumentCaptor.forClass(byte[].class);
        var endpoint = ArgumentCaptor.forClass(E2bConnectRpcTransport.Endpoint.class);
        verify(fixture.process, org.mockito.Mockito.times(3)).run(endpoint.capture(), eq("python3"),
                any(), payload.capture(), any());
        assertThat(endpoint.getAllValues()).allSatisfy(value -> assertThat(value.username()).isEqualTo("user"));
        var json = new tools.jackson.databind.json.JsonMapper();
        assertThat(json.readTree(payload.getAllValues().get(0)).path("createParents").asBoolean(true)).isFalse();
        assertThat(json.readTree(payload.getAllValues().get(1)).path("replaceExisting").asBoolean(true)).isFalse();
        assertThat(json.readTree(payload.getAllValues().get(1)).path("target").asText()).isEqualTo("/workspace/target");
        assertThat(json.readTree(payload.getAllValues().get(2)).path("recursive").asBoolean(true)).isFalse();
        org.mockito.Mockito.verifyNoInteractions(fixture.filesystem);
    }

    @Test
    void oneScopeBoundControlSecretSupportsCreateAndPauseWithProductionResolver() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        byte[] created;
        try (var input = getClass().getResourceAsStream("/e2b/fixtures/control/create-201.json")) {
            created = input.readAllBytes();
        }
        server.createContext("/", exchange -> {
            seen.add(exchange.getRequestURI().getPath());
            assertThat(exchange.getRequestHeaders().getFirst("X-API-Key")).isEqualTo("control-secret");
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().endsWith("/timeout")) {
                allowed.set(false);
                exchange.sendResponseHeaders(204, -1);
            } else if (exchange.getRequestURI().getPath().endsWith("/pause")) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(201, created.length);
                exchange.getResponseBody().write(created);
            }
            exchange.close();
        });
        server.start();
        try {
            var properties = new E2bSandboxProperties();
            properties.setAllowInsecureHttpForTests(true);
            String controlBaseUri = "http://127.0.0.1:" + server.getAddress().getPort();
            var secrets = mock(SandboxProviderCredentialPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            when(secrets.use(any(), any(), any(), any(), any())).thenAnswer(call -> {
                if (!allowed.get()) throw new IllegalStateException("credential revoked");
                java.util.function.Function<byte[], ?> action = call.getArgument(4);
                return action.apply("control-secret".getBytes(StandardCharsets.UTF_8));
            });
            var json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
            var adapter = new E2bApiSdkAdapter(new E2bProviderBindingCodec(json, properties),
                    new E2bSessionMaterialCodec(json), mock(E2bProcessConnectClient.class),
                    mock(E2bFilesystemConnectClient.class), mock(E2bEnvdRestClient.class), secrets,
                    mock(SandboxPortLeaseAuthority.class), properties, Clock.fixed(NOW, ZoneOffset.UTC));
            var request = new SandboxCreateProviderRequest(7001L, DIGEST, DIGEST, Duration.ofHours(1));
            var prepared = adapter.prepareCreateBinding(preparation(
                    "{\"controlBaseUri\":\"" + controlBaseUri + "\",\"apiKeyReference\":\"e2b-api\","
                            + "\"templateId\":\"template-v1\"}"), request);
            var result = adapter.create(context(prepared, SandboxOperationType.SANDBOX_CREATE, Optional.empty()), request);
            assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
            var material = ((SandboxProviderSessionUpdate.Replace)
                    ((SandboxProviderOperationResult.Completed) result).sessionUpdate()).material();
            assertThat(adapter.pause(context(prepared, SandboxOperationType.SANDBOX_PAUSE, Optional.of(material)),
                    new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest(
                            new SandboxProviderInstanceReference("sandbox-123"))))
                    .isInstanceOf(SandboxProviderOperationResult.Completed.class);
            assertThat(adapter.renew(context(prepared, SandboxOperationType.SANDBOX_RENEW, Optional.of(material)),
                    new SandboxRenewProviderRequest(new SandboxProviderInstanceReference("sandbox-123"), NOW.plusSeconds(600))))
                    .isNotInstanceOf(SandboxProviderOperationResult.Completed.class);
            assertThat(seen).containsExactly("/sandboxes", "/sandboxes/sandbox-123/pause",
                    "/sandboxes/sandbox-123/timeout");
        } finally {
            server.stop(0);
        }
    }

    private static Fixture fixture() {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
        E2bSandboxProperties properties = new E2bSandboxProperties();
        properties.setRequestTimeout(Duration.ofSeconds(5));
        SandboxProviderCredentialPort secrets = new SandboxProviderCredentialPort() {
        @Override
        public void validateReference(
            io.saasforge.metadata.MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
            String purpose
    ) {
            throw new AssertionError("Unused test capability: SandboxProviderCredentialPort.validateReference");
        }



            @Override
            public <T> T use(
                    SandboxRuntimeScope scope,
                    String providerCode,
                    io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
                    String purpose,
                    java.util.function.Function<byte[], T> action
            ) {
                byte[] value = "api-secret".getBytes(StandardCharsets.UTF_8);
                return action.apply(value);
            }
        };
        E2bControlPlaneClient control = mock(E2bControlPlaneClient.class);
        E2bProcessConnectClient process = mock(E2bProcessConnectClient.class);
        when(process.run(any(), any(), any(), any(), any())).thenReturn(helperResult("{\"status\":\"RUNNING\"}"));
        E2bFilesystemConnectClient filesystem = mock(E2bFilesystemConnectClient.class);
        E2bEnvdRestClient envd = mock(E2bEnvdRestClient.class);
        SandboxPortLeaseAuthority ports = mock(SandboxPortLeaseAuthority.class);
        E2bPortHttpTransport portHttp = mock(E2bPortHttpTransport.class);
        E2bProviderBindingCodec binding = new E2bProviderBindingCodec(objectMapper, properties);
        E2bApiSdkAdapter adapter = new E2bApiSdkAdapter(
                binding, new E2bSessionMaterialCodec(objectMapper), control, process, filesystem,
                envd, secrets, ports, properties, Clock.fixed(NOW, ZoneOffset.UTC), portHttp);
        return new Fixture(adapter, control, process, envd, ports, portHttp, filesystem);
    }

    private static SandboxProviderPreparationContext preparation() {
        return preparation("{\"controlBaseUri\":\"https://api.e2b.app\","
                + "\"apiKeyReference\":\"secret/e2b-api\",\"templateId\":\"template-v1\"}");
    }

    private static SandboxProviderPreparationContext preparation(String routeSnapshot) {
        return new SandboxProviderPreparationContext(
                SCOPE, 7001L, 9001L, DIGEST, "idem-9001", NOW, NOW.plusSeconds(30),
                routeSnapshot);
    }

    private static List<ProcessOuterClass.ProcessEvent> helperResult(String json) {
        return List.of(ProcessOuterClass.ProcessEvent.newBuilder().setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                        .setStdout(com.google.protobuf.ByteString.copyFromUtf8(json))).build(),
                ProcessOuterClass.ProcessEvent.newBuilder().setEnd(ProcessOuterClass.ProcessEvent.EndEvent.newBuilder()
                        .setExited(true).setExitCode(0)).build());
    }

    private static SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding prepared,
            SandboxOperationType type,
            Optional<SandboxProviderSessionMaterial> session
    ) {
        return context(prepared, type, session, new TestSandboxProviderEffectRecorder());
    }

    private static SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding prepared,
            SandboxOperationType type,
            Optional<SandboxProviderSessionMaterial> session,
            TestSandboxProviderEffectRecorder recorder
    ) {
        return new SandboxProviderRequestContext(
                SCOPE,
                new SandboxProviderOperationIdentity(9001L, type, 7001L, "idem-9001", DIGEST),
                DIGEST, DIGEST, prepared, recorder, session, Optional.empty(),
                "lease-1", 1L, NOW, NOW.plusSeconds(30));
    }

    private record Fixture(
            E2bApiSdkAdapter adapter,
            E2bControlPlaneClient control,
            E2bProcessConnectClient process,
            E2bEnvdRestClient envd,
            SandboxPortLeaseAuthority ports,
            E2bPortHttpTransport portHttp,
            E2bFilesystemConnectClient filesystem
    ) {
    }
}
