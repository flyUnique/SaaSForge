package io.saasforge.app.im.provider;

import java.time.Instant;
import java.util.Map;

/** Optional provider-owned device enrollment. Provider state is opaque until completion. */
public interface ImProviderEnrollment {
    ImProviderAdapter.Mode mode();
    Challenge start(ImProviderAdapter.Transport transport);
    Status poll(String state, String pin, ImProviderAdapter.Transport transport);

    enum Phase { WAIT_SCAN, WAIT_PIN, WAIT_MESSAGE, COMPLETE, EXPIRED }

    record Challenge(String qrContent, String state, Instant expiresAt) {
        @Override public String toString() { return "ImProviderEnrollmentChallenge[expiresAt=" + expiresAt + "]"; }
    }

    record Status(Phase phase, String state, String accountId, Map<String, String> settings, Map<String, String> secrets,
                  String instruction) {
        public Status(Phase phase, String state, String accountId, Map<String, String> settings, Map<String, String> secrets) {
            this(phase, state, accountId, settings, secrets, null);
        }
        @Override public String toString() { return "ImProviderEnrollmentStatus[phase=" + phase + "]"; }
    }
}
