package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort;

import java.time.Clock;

/** Reconciles native facts after a process/job crash; it never performs a provider call. */
public final class OAuthPlatformRecovery implements AsyncJobReconciliationContributor {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(OAuthPlatformRecovery.class);
    private final OAuthPlatformRecoveryScanPort scan;
    private final OAuthTokenService tokens;
    private final Clock clock;
    private OAuthPlatformRecoveryScanPort.Cursor cursor;
    public OAuthPlatformRecovery(OAuthPlatformRecoveryScanPort scan, OAuthTokenService tokens, Clock clock) {
        this.scan = scan; this.tokens = tokens; this.clock = clock;
    }
    @Override public synchronized void reconcile(int limit) {
        if (limit <= 0) return;
        var candidates = scan.scanPlatformRecoverable(clock.instant(), cursor, Math.min(limit, 100));
        if (candidates.isEmpty()) { cursor = null; return; }
        for (var candidate : candidates) {
            cursor = candidate.cursor();
            try { tokens.recover(candidate.scope(), candidate.operationId()); }
            catch (RuntimeException unavailable) { LOG.warn("OAUTH_FACT_RECOVERY_UNAVAILABLE"); }
        }
    }
}
