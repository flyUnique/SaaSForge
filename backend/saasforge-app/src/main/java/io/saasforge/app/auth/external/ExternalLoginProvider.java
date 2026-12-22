package io.saasforge.app.auth.external;

import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.client.AppClientContext;

import java.net.URI;
import java.util.Map;
import java.util.List;
import java.util.Set;

/** Provider-neutral browser login contract. Provider protocols stay behind this boundary. */
public interface ExternalLoginProvider {
    String code();

    String displayName();

    boolean available(AppClientContext client);

    boolean acceptsOrigin(AppClientContext client, String origin);

    Set<String> callbackQueryParameters();

    ExternalLoginStart start(AppClientContext client, String challengeDigest);

    default ExternalLoginStart start(AppClientContext client, String challengeDigest, String loginEntryCode) {
        if (loginEntryCode != null && !loginEntryCode.isBlank()) {
            throw new IllegalArgumentException("This external login provider has no tenant login entries");
        }
        return start(client, challengeDigest);
    }

    default List<ExternalLoginEntry> loginEntries(AppClientContext client) {
        return available(client) ? List.of(new ExternalLoginEntry(null, displayName(), null)) : List.of();
    }

    URI callback(String attemptCode, Map<String, String> parameters);

    AdminLoginOutcome exchange(AppClientContext client, String code, String verifier);
}
