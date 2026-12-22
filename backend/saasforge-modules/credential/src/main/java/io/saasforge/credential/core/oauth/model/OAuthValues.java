package io.saasforge.credential.core.oauth.model;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public final class OAuthValues {
    private OAuthValues() { }
    public static String text(String value,int maximumLength) {
        if (value == null || value.isBlank() || value.length() > maximumLength || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("OAUTH_PUBLIC_VALUE_INVALID");
        }
        return value;
    }
    public static Set<String> audiences(Set<String> values) {
        if (values == null || values.size() > 100) throw new IllegalArgumentException("OAUTH_AUDIENCES_INVALID");
        values.forEach(value -> text(value,512));
        return Set.copyOf(values);
    }
    public static URI endpoint(URI value,int maximumLength) {
        try {
            HttpsOrigins.canonical(value);
            if (value.toString().length() > maximumLength || value.getRawQuery() != null) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException invalid) { throw new IllegalArgumentException("OAUTH_ENDPOINT_INVALID"); }
    }
    public static String execution(String value) { return MetadataMaintenanceActor.system(value).executionReference(); }
    public static long cas(long value) {
        if (value < 0) throw new IllegalArgumentException("OAUTH_CAS_INVALID");
        return value;
    }
    public static void chronology(Instant createdAt,Instant updatedAt) {
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(updatedAt);
        if (updatedAt.isBefore(createdAt)) throw new IllegalArgumentException("OAUTH_TIME_INVALID");
    }
}
