package io.saasforge.app.credential.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OAuthPlatformRecoveryTest {
    @Test void crashRecoveryUsesPersistedScopesAndNeverDispatchesAndAdvancesPastAPoisonEntry() {
        Instant now=Instant.parse("2026-11-06T00:00:00Z");
        var scan=mock(OAuthPlatformRecoveryScanPort.class);
        var tokens=mock(OAuthTokenService.class);
        var first=new OAuthPlatformRecoveryScanPort.Candidate(new CredentialScope(10L,20L),21L,41L,now);
        var second=new OAuthPlatformRecoveryScanPort.Candidate(new CredentialScope(11L,20L),22L,42L,now);
        when(scan.scanPlatformRecoverable(eq(now),any(),eq(10))).thenReturn(List.of(first,second),List.of());
        org.mockito.Mockito.doThrow(new IllegalStateException("database unavailable")).when(tokens).recover(first.scope(),41L);
        var recovery=new OAuthPlatformRecovery(scan,tokens,Clock.fixed(now,ZoneOffset.UTC));
        recovery.reconcile(10); recovery.reconcile(10);
        verify(tokens).recover(first.scope(),41L); verify(tokens).recover(second.scope(),42L);
        verify(tokens,org.mockito.Mockito.never()).dispatchAndRecord(any(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
        verify(scan,times(2)).scanPlatformRecoverable(eq(now),any(),eq(10));
    }
}
