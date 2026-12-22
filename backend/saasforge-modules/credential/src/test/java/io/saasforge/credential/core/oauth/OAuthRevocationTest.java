package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.testsupport.OAuthAuthorizationFixture;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthRevocationTest {
    @Test void localRevocationImmediatelyFencesAnAlreadyPreparedRefreshWithoutSendingIt() {
        var f=new OAuthAuthorizationFixture(); var operation=f.base.prepare();
        var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
        var revoked=f.service.revoke(f.user(),connection.id(),connection.versionNo(),false);
        assertThat(revoked.remoteOperationId()).isNull();
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
        assertThat(f.base.currentRefreshToken()).isNull();
        f.tokens.dispatchAndRecord(f.base.scope, operation, operation, 1);
        assertThat(f.base.endpoint.calls()).isZero();
        assertThat(f.base.oauth.operation(f.base.scope,operation,false).orElseThrow().active()).isFalse();
    }
    @Test void revokingAnAlreadyDispatchedRefreshRecordsUnknownRatherThanPretendingCancellationRolledBackTheCall() {
        var f=new OAuthAuthorizationFixture(); var operation=f.base.prepare();
        f.base.endpoint.success("late-access","late-refresh",600,java.util.Set.of("read"));
        f.base.endpoint.beforeReturn=()-> {
            var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
            f.service.revoke(f.user(),connection.id(),connection.versionNo(),false);
        };
        f.tokens.dispatchAndRecord(f.base.scope, operation, operation, 1);
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
        assertThat(f.base.oauth.operation(f.base.scope,operation,false).orElseThrow().state()).isEqualTo(OAuthTokenOperation.State.UNKNOWN);
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
        assertThat(f.base.currentRefreshToken()).isNull();
    }
    @Test void remoteUnknownCannotReviveLocalAuthorizationOrAutomaticallyResend() {
        var f=new OAuthAuthorizationFixture(); f.enableRevocationEndpoint();
        var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
        var revoked=f.service.revoke(f.user(),connection.id(),connection.versionNo(),true);
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
        assertThat(f.base.currentRefreshToken()).isNull();
        f.base.endpoint.unknown();
        assertThatThrownBy(()->f.tokens.dispatchAndRecord(f.base.scope, revoked.remoteOperationId(), revoked.remoteOperationId(), 1)).hasMessageContaining("OAUTH_");
        var op=f.base.oauth.operation(f.base.scope,revoked.remoteOperationId(),false).orElseThrow();
        assertThat(op.state()).isEqualTo(OAuthTokenOperation.State.UNKNOWN);
        assertThat(op.revocation()).isNull();
        f.tokens.recover(f.base.scope,op.id()); f.tokens.dispatchAndRecord(f.base.scope, op.id(), op.id(), 1);
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
        assertThat(f.base.availableTokens()).isZero();
    }
    @Test void remoteHttp200PublishesOnlyTheRevocationFactAndDestroysRequestMaterial() {
        var f=new OAuthAuthorizationFixture(); f.enableRevocationEndpoint();
        var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
        var revoked=f.service.revoke(f.user(),connection.id(),connection.versionNo(),true);
        f.base.endpoint.raw(200,"ignored body");
        f.tokens.dispatchAndRecord(f.base.scope, revoked.remoteOperationId(), revoked.remoteOperationId(), 1);
        f.base.clock.advance(31);
        f.tokens.recover(f.base.scope,revoked.remoteOperationId());
        var op=f.base.oauth.operation(f.base.scope,revoked.remoteOperationId(),false).orElseThrow();
        assertThat(op.state()).isEqualTo(OAuthTokenOperation.State.PUBLISHED);
        assertThat(op.revocation()).isNull(); assertThat(op.returnedResponse()).isNull();
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
        assertThat(f.base.endpoint.lastRevocationToken()).isEqualTo("refresh-initial");
        assertThat(f.base.availableTokens()).isZero();
    }
    @Test void aConnectionWithoutARegisteredRemoteEndpointStillRevokesLocally() {
        var f=new OAuthAuthorizationFixture(); var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
        assertThat(f.service.revoke(f.user(),connection.id(),connection.versionNo(),true).remoteOperationId()).isNull();
        assertThat(f.base.connectionState()).isEqualTo("REVOKED");
    }
}
