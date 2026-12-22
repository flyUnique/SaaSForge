package io.saasforge.credential.core.oauth.model;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public final class OAuthScopes {
    private OAuthScopes() { }

    public static Set<String> validated(Set<String> scopes) {
        if (scopes == null || scopes.size() > 100 || scopes.stream().anyMatch(value -> value == null || value.isEmpty()
                || value.length() > 200 || value.chars().anyMatch(c -> c < 0x21 || c > 0x7e || c == '"' || c == '\\'))) {
            throw new IllegalArgumentException("OAUTH_SCOPES_INVALID");
        }
        return Set.copyOf(scopes);
    }

    public static Set<String> parse(String value) {
        if (value == null || value.length() > 20100) throw new IllegalArgumentException("OAUTH_SCOPES_INVALID");
        return validated(Arrays.stream(value.split(" +", -1)).filter(s -> !s.isEmpty()).collect(Collectors.toSet()));
    }

    public static String format(Set<String> scopes) { return String.join(" ", validated(scopes).stream().sorted().toList()); }
}
