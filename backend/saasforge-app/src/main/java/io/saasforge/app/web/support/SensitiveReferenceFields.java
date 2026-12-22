package io.saasforge.app.web.support;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Classifies JSON field names that carry server-owned references. */
public final class SensitiveReferenceFields {
    private static final Set<String> PROTECTED_REQUEST_FIELDS = Set.of(
            "appid",
            "tenantid",
            "sourceappid",
            "provideraccountid",
            "providerorganizationid",
            "providersealid",
            "providerflowid",
            "providerfileid",
            "externalproviderfileid",
            "providerreference",
            "conversionreference",
            "filedownloadurl",
            "downloadurl",
            "storagekey",
            "storageurl",
            "storageuri",
            "storagepath",
            "objectkey",
            "objecturl",
            "objecturi",
            "objectpath",
            "presignedurl",
            "presigneduri",
            "signurl",
            "customersignurl",
            "callbackpayload"
    );
    private static final Set<String> FULL_QUALIFIERS = Set.of("provider", "storage", "object", "presigned");
    private static final Set<String> REQUEST_REFERENCES = Set.of("id", "key", "url", "uri", "path", "token", "reference");
    private static final Set<String> RESPONSE_REFERENCES = Set.of("id", "key", "url", "uri", "path", "token");
    private static final Set<String> TRANSFER_QUALIFIERS = Set.of("download", "upload");
    private static final Set<String> TRANSFER_REFERENCES = Set.of("url", "uri", "path", "token");
    private static final Set<String> SIGN_QUALIFIERS = Set.of("sign", "signed", "signing");
    private static final Set<String> SIGN_REFERENCES = Set.of("url", "uri");

    private SensitiveReferenceFields() {
    }

    public static boolean isProtectedRequestField(String field) {
        return PROTECTED_REQUEST_FIELDS.contains(normalize(field)) || matchesReference(field, REQUEST_REFERENCES);
    }

    public static boolean isSensitiveResponseField(String field, Set<String> normalizedAliases) {
        return normalizedAliases.contains(normalize(field)) || matchesReference(field, RESPONSE_REFERENCES);
    }

    private static String normalize(String field) {
        return field.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }

    private static boolean matchesReference(String field, Set<String> fullReferences) {
        String separated = field
                .replaceAll("([A-Z]+)([A-Z][a-z])", "$1_$2")
                .replaceAll("([a-z0-9])([A-Z])", "$1_$2");
        List<String> tokens = Arrays.stream(separated.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(token -> !token.isBlank())
                .toList();
        return containsAny(tokens, FULL_QUALIFIERS) && containsAny(tokens, fullReferences)
                || containsAny(tokens, TRANSFER_QUALIFIERS) && containsAny(tokens, TRANSFER_REFERENCES)
                || containsAny(tokens, SIGN_QUALIFIERS) && containsAny(tokens, SIGN_REFERENCES);
    }

    private static boolean containsAny(List<String> tokens, Set<String> candidates) {
        return tokens.stream().anyMatch(candidates::contains);
    }
}
