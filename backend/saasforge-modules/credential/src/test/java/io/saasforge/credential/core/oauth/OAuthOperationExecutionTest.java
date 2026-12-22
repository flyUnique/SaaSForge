package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthOperationExecutionTest {
    @Test void persistedExecutionCannotWidenItsCapturedProtocolTimeout() {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"), null);
        var op = f.oauth.operation(f.scope, f.prepare(), false).orElseThrow();
        var tooLong = new io.saasforge.credential.core.oauth.model.OAuthOperationExecution(71L,1,op.createdAt(),op.createdAt().plusSeconds(11));
        assertThatThrownBy(() -> new io.saasforge.credential.core.oauth.model.OAuthTokenOperation(op.id(),op.key(),op.registrationId(),op.kind(),
                op.refreshGrantId(),op.refreshVersion(),op.generation(),op.authorizationAttemptId(),op.consumer(),op.consumerVersion(),op.usePurpose(),
                op.resourceTarget(),op.requestedBy(),op.requestedExecutionReference(),op.deadline(),op.state(),op.dispatchedAt(),op.returnedAt(),
                op.responseStatus(),op.returnedResponse(),op.errorCode(),op.versionNo(),op.createdAt(),op.updatedAt(),op.revocation(),10,tooLong))
                .hasMessage("OAUTH_EXECUTION_DEADLINE_INVALID");
    }
    @Test void aWorkerThatLosesItsActualAttemptDuringPreparationNeverSendsOrConsumesRefresh() {
        var f = OAuthTestFixture.authorizationCode(Set.of("read"), Set.of("read"));
        Long id = f.prepare();
        f.endpoint.beforePrepare = () -> f.workerRunning = false;
        f.endpoint.success("never-sent", "never-rotated", 100, Set.of("read"));
        assertThatThrownBy(() -> f.dispatchAndRecord(id)).hasMessageContaining("OAUTH_TOKEN_UNAVAILABLE");
        assertThat(f.endpoint.calls()).isZero();
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
        assertThat(f.connectionState()).isEqualTo("READY");
    }
    @Test void terminalJobRecoversKnownReturnedRefreshInsteadOfLosingTheRotatedMaterial() {
        var f = OAuthTestFixture.authorizationCode(Set.of("read"), Set.of("read"));
        Long id = f.prepare();
        f.endpoint.success("returned-access", "returned-refresh", 100, Set.of("read"));
        f.dispatchAndRecord(id);
        f.clock.advance(45);
        f.tokens.jobTerminated(f.scope, id, id, 1);
        assertThat(f.operationStates()).containsExactly("PUBLISHED");
        assertThat(f.currentRefreshToken()).isEqualTo("returned-refresh");
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test void queueTimeDoesNotStartProtocolTimeAndExecutionSnapshotCannotBeReplaced() {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"), null);
        var use = f.use();
        Long id = f.tokens.prepareOperation(new CredentialUseContext(use.securityContext(), use.consumer(), use.purpose(),
                use.target(), f.clock.instant().plusSeconds(60), use.executionReference(), use.consumerVersion()), f.binding.id());
        var queued = f.oauth.operation(f.scope, id, false).orElseThrow();
        assertThat(queued.execution()).isNull();
        f.clock.advance(20);
        var running = queued.startExecution(71L, 1, f.clock.instant());
        assertThat(running.requestDeadline()).isEqualTo(queued.createdAt().plusSeconds(30));
        assertThat(running.deadline()).isEqualTo(queued.createdAt().plusSeconds(60));
        assertThatThrownBy(() -> running.startExecution(72L, 2, f.clock.instant())).hasMessage("OAUTH_EXECUTION_ALREADY_STARTED");
        assertThatThrownBy(queued::requestDeadline).hasMessage("OAUTH_EXECUTION_REQUIRED");
        assertThat(queued.sameAuthority(running)).isFalse();
    }
    @Test void remainingOuterBudgetCapsExecutionAndExpiredQueueNeverObtainsExecutionAuthority() {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"), null);
        Long id = f.prepare();
        var queued = f.oauth.operation(f.scope, id, false).orElseThrow();
        f.clock.advance(27);
        var running = queued.startExecution(71L, 1, f.clock.instant());
        assertThat(running.requestDeadline()).isEqualTo(queued.deadline());
        f.clock.advance(3);
        assertThatThrownBy(() -> queued.startExecution(71L, 1, f.clock.instant())).hasMessage("OAUTH_OPERATION_DEADLINE");
    }
    @Test void expiredQueuePreservesUnconsumedRefreshFamily() {
        var f = OAuthTestFixture.authorizationCode(Set.of("read"), Set.of("read"));
        Long id = f.prepare();
        f.clock.advance(31);
        f.tokens.recover(f.scope, id);
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
        assertThat(f.connectionState()).isEqualTo("READY");
        assertThat(f.endpoint.calls()).isZero();
        assertThat(f.operationStates()).containsExactly("CANCELLED");
    }
}
