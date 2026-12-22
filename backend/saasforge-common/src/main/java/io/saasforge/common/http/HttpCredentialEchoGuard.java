package io.saasforge.common.http;

import java.util.Objects;
import java.util.function.Consumer;

/** Prevents a credential echoed by a provider from reaching the caller, including across deltas. */
public final class HttpCredentialEchoGuard {
    private final String secret;
    private String pending = "";

    public HttpCredentialEchoGuard(String secret) {
        if (Objects.requireNonNull(secret).isEmpty()) throw new IllegalArgumentException("HTTP_PROVIDER_CREDENTIAL_EMPTY");
        this.secret = secret;
    }

    public void requireNoEcho(String value) {
        if (value != null && value.contains(secret)) throw new ProviderHttpCredentials.Echo();
    }

    public void delta(String fragment, Consumer<String> listener) {
        String combined = pending + fragment;
        requireNoEcho(combined);
        int held = Math.min(combined.length(), secret.length() - 1);
        while (held > 0 && !combined.regionMatches(combined.length() - held, secret, 0, held)) held--;
        int safeLength = combined.length() - held;
        pending = combined.substring(safeLength);
        if (safeLength > 0) listener.accept(combined.substring(0, safeLength));
    }

    public void finish(Consumer<String> listener) {
        if (!pending.isEmpty()) listener.accept(pending);
        pending = "";
    }
}
