package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxProviderRequestContractTest {

    @Test
    void restoreRecoveryRequiresMatchingCompletionAttemptEvenWithKnownReference() {
        var reference = new SandboxProviderInstanceReference("existing-instance");
        var attempt = new SandboxProviderResourceAttempt(SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                9001L, SandboxOperationType.SNAPSHOT_RESTORE, digest('a'));
        var request = new SandboxProviderListRequest(List.of(new SandboxProviderInstanceSelector(
                7001L, Optional.of(reference), "scope-tag-1", Optional.of(attempt))));
        assertThatThrownBy(() -> request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L, reference, "scope-tag-1", SandboxInstanceStatus.RUNNING))))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("resource attempt");
        assertThat(request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L, reference, "scope-tag-1", SandboxInstanceStatus.RUNNING, Optional.of(attempt)))))
                .hasSize(1);
    }

    @Test
    void sessionReplacementAttemptIsReservedForSandboxRenew() {
        assertThat(new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT,
                9002L,
                SandboxOperationType.SANDBOX_RENEW,
                digest('b')
        ).kind()).isEqualTo(SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT);

        assertThatThrownBy(() -> new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT,
                9002L,
                SandboxOperationType.SANDBOX_CREATE,
                digest('b')
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SESSION_REPLACEMENT");
    }

    @Test
    void providerEffectCannotConfirmAnEffectThatWasNotPending() {
        SandboxProviderEffectState state = SandboxProviderEffectState.initial();

        assertThatThrownBy(() -> state.advance(
                SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED,
                digest('c')
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NOT_STARTED");
    }

    @Test
    void providerEffectSupportsBothControlFirstAndDataFirstOrders() {
        SandboxProviderEffectState controlFirst = SandboxProviderEffectState.initial()
                .advance(SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, digest('d'))
                .advance(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, digest('d'))
                .advance(SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('e'))
                .advance(SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, digest('e'))
                .advance(SandboxProviderEffectPhase.COMPLETE, digest('e'));
        SandboxProviderEffectState dataFirst = SandboxProviderEffectState.initial()
                .advance(SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('f'))
                .advance(SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, digest('f'))
                .advance(SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, digest('a'))
                .advance(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, digest('a'))
                .advance(SandboxProviderEffectPhase.COMPLETE, digest('a'));

        assertThat(controlFirst.phase()).isEqualTo(SandboxProviderEffectPhase.COMPLETE);
        assertThat(controlFirst.version()).isEqualTo(5L);
        assertThat(dataFirst.phase()).isEqualTo(SandboxProviderEffectPhase.COMPLETE);
        assertThat(dataFirst.version()).isEqualTo(5L);
    }

    @Test
    void providerEffectReconciliationCanOnlyReturnToProvableProgress() {
        SandboxProviderEffectState reconciling = SandboxProviderEffectState.initial()
                .advance(SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, digest('b'))
                .advance(SandboxProviderEffectPhase.RECONCILING, digest('b'));

        assertThat(reconciling.advance(
                SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED,
                digest('b')
        ).phase()).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED);
        assertThatThrownBy(() -> reconciling.advance(
                SandboxProviderEffectPhase.COMPLETE,
                digest('b')
        )).isInstanceOf(IllegalStateException.class);
    }

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);

    @Test
    void systemActorKeepsExecutionReferenceWithoutForgingPrincipalId() {
        SandboxActorRef actor = new SandboxActorRef("SYSTEM", null, "async-job-9001");

        assertThat(actor.actorType()).isEqualTo("SYSTEM");
        assertThat(actor.actorId()).isNull();
        assertThat(actor.executionReference()).isEqualTo("async-job-9001");
        assertThatThrownBy(() -> new SandboxActorRef("SYSTEM", null, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executionReference");
    }

    @Test
    void workspacePathIsCanonicalRelativeAndPortable() {
        assertThat(new SandboxWorkspacePath("workspace\\out.txt").value()).isEqualTo("workspace/out.txt");

        assertThatThrownBy(() -> new SandboxWorkspacePath("/workspace/out.txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("relative");
        assertThatThrownBy(() -> new SandboxWorkspacePath("C:\\workspace\\out.txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("relative");
        assertThatThrownBy(() -> new SandboxWorkspacePath("workspace/../secret.txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("canonical");
    }

    @Test
    void providerListRequestIsBoundedAndValidatesProviderIdentity() {
        SandboxProviderInstanceReference expectedReference = new SandboxProviderInstanceReference("provider-sandbox-1");
        SandboxProviderListRequest request = new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(
                        7001L,
                        Optional.of(expectedReference),
                        "scope-tag-1",
                        Optional.empty()
                )), 1);

        List<SandboxProviderInstanceView> accepted = request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L,
                expectedReference,
                "scope-tag-1",
                SandboxInstanceStatus.RUNNING
        )));

        assertThat(accepted).hasSize(1);
        assertThatThrownBy(() -> new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(7001L, Optional.of(expectedReference), "scope-tag-1", Optional.empty()),
                new SandboxProviderInstanceSelector(7001L, Optional.of(expectedReference), "scope-tag-1", Optional.empty())
        ), 2)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate");
        assertThatThrownBy(() -> request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L,
                new SandboxProviderInstanceReference("provider-sandbox-other"),
                "scope-tag-1",
                SandboxInstanceStatus.RUNNING
        )))).isInstanceOf(SandboxProtocolException.class);
    }

    @Test
    void providerListRequestValidatesRecoveryAttemptWhenReferenceIsUnknown() {
        SandboxProviderResourceAttempt attempt = new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                9001L,
                SandboxOperationType.SANDBOX_CREATE,
                digest('a')
        );
        SandboxProviderListRequest request = new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(
                        7001L,
                        Optional.empty(),
                        "scope-tag-1",
                        Optional.of(attempt)
                )), 1);

        List<SandboxProviderInstanceView> accepted = request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L,
                new SandboxProviderInstanceReference("provider-sandbox-recovered"),
                "scope-tag-1",
                SandboxInstanceStatus.RUNNING,
                Optional.of(attempt)
        )));

        assertThat(accepted).hasSize(1);
        assertThatThrownBy(() -> request.validateResult(List.of(new SandboxProviderInstanceView(
                7001L,
                new SandboxProviderInstanceReference("provider-sandbox-recovered"),
                "scope-tag-1",
                SandboxInstanceStatus.RUNNING
        )))).isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("resource attempt");
    }

    @Test
    void processListRequestValidatesProviderResultBoundsAndDuplicates() {
        SandboxProcessListRequest request = new SandboxProcessListRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1"),
                1
        );

        List<SandboxProviderProcessView> accepted = request.validateResult(List.of(
                new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING")
        ));

        assertThat(accepted).hasSize(1);
        assertThatThrownBy(() -> request.validateResult(List.of(
                new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING"),
                new SandboxProviderProcessView(8002L, "provider-process-2", "RUNNING")
        ))).isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> new SandboxProcessListRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1"),
                2
        ).validateResult(List.of(
                new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING"),
                new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING")
        ))).isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("duplicate");
    }

    @Test
    void fileListRequestValidatesProviderResultBounds() {
        SandboxFileListRequest request = new SandboxFileListRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1"),
                new SandboxWorkspacePath("workspace"),
                1
        );

        List<SandboxFileEntry> accepted = request.validateResult(List.of(
                new SandboxFileEntry(new SandboxWorkspacePath("workspace/out.txt"), false, 12)
        ));

        assertThat(accepted).hasSize(1);
        assertThatThrownBy(() -> request.validateResult(List.of(
                new SandboxFileEntry(new SandboxWorkspacePath("workspace/out-1.txt"), false, 12),
                new SandboxFileEntry(new SandboxWorkspacePath("workspace/out-2.txt"), false, 12)
        ))).isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void fileWatchActionsRequireAnExplicitBoundedCursorContract() {
        var instance = new SandboxProviderInstanceReference("provider-sandbox-1");
        var path = new SandboxWorkspacePath("workspace");

        var poll = new SandboxFileWatchRequest(
                instance,
                path,
                true,
                SandboxFileWatchAction.POLL,
                Optional.of("watch-1"),
                17,
                Duration.ofSeconds(30));

        assertThat(poll.afterSequence()).isEqualTo(17);
        assertThatThrownBy(() -> new SandboxFileWatchRequest(
                instance,
                path,
                true,
                SandboxFileWatchAction.CREATE,
                Optional.of("watch-1"),
                0,
                Duration.ZERO)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CREATE");
        assertThatThrownBy(() -> new SandboxFileWatchRequest(
                instance,
                path,
                true,
                SandboxFileWatchAction.POLL,
                Optional.empty(),
                0,
                Duration.ZERO)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("watchId");
        assertThatThrownBy(() -> new SandboxFileWatchRequest(
                instance,
                path,
                true,
                SandboxFileWatchAction.POLL,
                Optional.of("watch-1"),
                0,
                Duration.ofSeconds(31))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("waitTimeout");
    }

    @Test
    void operationCommandCarriesTypedProviderRequestWithoutWrapperPayload() {
        SandboxProviderRequest request = new SandboxInspectProviderRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1")
        );

        SandboxOperationCommand command = new SandboxOperationCommand(
                SCOPE,
                SandboxActorRef.sysUser(99L),
                7001L,
                SandboxOperationType.SANDBOX_INSPECT,
                request,
                "inspect-7001"
        );

        assertThat(command.request()).isSameAs(request);
        assertThatThrownBy(() -> new SandboxOperationCommand(
                SCOPE,
                SandboxActorRef.sysUser(99L),
                7001L,
                SandboxOperationType.PROCESS_START,
                request,
                "wrong-type"
        )).isInstanceOf(SandboxProtocolException.class)
                .hasMessageContaining("provider request");
    }

    private static String digest(char character) {
        return "sha256:" + String.valueOf(character).repeat(64);
    }
    @org.junit.jupiter.api.Test
    void requesterBoundariesRejectTechnicalKindsAndForgedHumanActors() {
        for (String type : java.util.List.of("ANONYMOUS", "FILE_PARSE_STAGE", "SANDBOX_RECONCILER")) {
            assertThatThrownBy(() -> new SandboxActorRef(type, null, "real-execution"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin(type,null,"real-execution","reason"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new SandboxActorRef("SYS_USER",null,"system-execution"))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
