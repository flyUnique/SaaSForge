package io.saasforge.audit.domain;

import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigInteger;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Current audit payload boundaries, independent of database initialization or data conversion. */
class MetadataReleaseAuditPayloadPolicyTest {
    private static final java.util.List<String> RELEASE_TYPES = java.util.List.of(
            "METADATA_RELEASE_ATTACHMENT", "METADATA_RELEASE_INSTALLATION", "INSTALLED_ARTIFACT", "METADATA_RELEASE");

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> unreadableReleaseValues() {
        var cases = new java.util.ArrayList<org.junit.jupiter.params.provider.Arguments>();
        for (String type : RELEASE_TYPES) {
            var references = type.equals("METADATA_RELEASE_INSTALLATION") ? java.util.List.of("1234567890123", "123456789012345678", "12345678901234567X",
                    "12345678901234567x", "http://example.invalid", "HTTPS://example.invalid", "s3://bucket/key",
                    "OsS://bucket/key", "gs://bucket/key", "\u2003", "r".repeat(201), "😀".repeat(101)) : java.util.List.of("1234567890123");
            for (String value : references) {
                cases.add(org.junit.jupiter.params.provider.Arguments.of(type, "execution_reference", value));
            }
            if (!type.equals("METADATA_RELEASE_ATTACHMENT")) {
                var reasons = type.equals("METADATA_RELEASE_INSTALLATION") ? java.util.List.of("1234567890123", "123456789012345678", "12345678901234567X",
                        "12345678901234567x", " https://example.invalid", " HTTP://example.invalid", " s3://bucket/key",
                        " OsS://bucket/key", " gs://bucket/key", "", "\u2003", "reason\nline", "reason\u0085line",
                        "reason\u009fline", "\u1680\u2000\u2006\u2008\u200a\u2028\u2029\u205f\u3000")
                        : java.util.List.of("12345678901234567X", " https://example.invalid");
                for (String value : reasons) {
                    cases.add(org.junit.jupiter.params.provider.Arguments.of(type, "reason", value));
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest
    @MethodSource("unreadableReleaseValues")
    void rejectsUnreadableReleasePayloads(String type, String field, String value) {
        String reference = field.equals("execution_reference") ? value : null;
        String reason = type.equals("METADATA_RELEASE_ATTACHMENT") ? "revision:3" : field.equals("reason") ? value : "READY";
        assertThatThrownBy(() -> validateRelease(type, releasePayload(type, 101, reference, reason)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"METADATA_RELEASE_ATTACHMENT, 0", "METADATA_RELEASE_INSTALLATION, 0",
            "INSTALLED_ARTIFACT, 0", "METADATA_RELEASE, 0", "METADATA_RELEASE_INSTALLATION, -1"})
    void rejectsNonPositiveInstallationIds(String type, long installation) {
        assertThatThrownBy(() -> validateRelease(type, releasePayload(type, installation, "transfer:71",
                type.equals("METADATA_RELEASE_ATTACHMENT") ? "revision:3" : "READY")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("installationId");
    }

    @Test
    void rejectsOutOfRangeAttachmentVersion() {
        var payload = releasePayload("METADATA_RELEASE_ATTACHMENT", 101, "transfer:71", "revision:3");
        payload.put("versionNo", new BigInteger("9223372036854775808"));
        assertThatThrownBy(() -> validateRelease("METADATA_RELEASE_ATTACHMENT", payload))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("versionNo");
    }

    @Test
    void acceptsPermittedReleasePayloadBoundaries() {
        String[] references = {null, "123456789012", "ref:1234567890123", "r".repeat(200), "😀".repeat(100), "transfer:71", "ref:2007", "ref:202f"};
        String[] reasons = {null, "123456789012", " 1234567890123 ", "why https://example.invalid", "😀".repeat(500), "\u00a0", "\u2007", "\u202f"};
        for (String type : RELEASE_TYPES) {
            for (int n = 0; n < references.length; n++) {
                String reason = type.equals("METADATA_RELEASE_ATTACHMENT") ? "revision:" + (n == 0 ? "0" : "9223372036854775807") : reasons[n];
                validateRelease(type, releasePayload(type, 1234567890123L + n, references[n], reason));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"purposeCode, request 123", "failureCode, request 123", "executionReference, request 123",
            "purposeCode, http://example.invalid", "executionReference, HTTPS://example.invalid", "failureCode, s3://bucket/key",
            "purposeCode, OsS://bucket/key", "failureCode, gs://bucket/key", "executionReference, 1234567890123",
            "purposeCode, 123456789012345678", "failureCode, 12345678901234567X", "executionReference, 12345678901234567x"})
    void rejectsUnreadableVerificationSummaries(String field, String value) {
        var payload = new java.util.LinkedHashMap<String, Object>(Map.of(
                "purposeCode", "LOGIN", "result", "SENT", "executionReference", "request:123"));
        payload.put(field, value);
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("verification.attempt", "verification_challenge",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.SUMMARY_ONLY, payload))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("payload." + field);
    }

    @Test
    void acceptsPermittedVerificationSummaries() {
        for (Map<String, Object> payload : java.util.List.of(
                Map.<String, Object>of("purposeCode", "LOGIN", "result", "SENT", "executionReference", "request.123_:/#=+-"),
                Map.<String, Object>of("purposeCode", "LOGIN", "result", "FAILED", "executionReference", "123456789012",
                        "failureCode", "ref:1234567890123"))) {
            assertThat(AuditPayloadPolicyGuard.validate("verification.attempt", "verification_challenge",
                    AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.SUMMARY_ONLY, payload)).isEqualTo(payload);
        }
    }

    private static String releaseAction(String type) {
        return switch (type) {
            case "METADATA_RELEASE_ATTACHMENT" -> "ATTACHMENT_RECEIVED";
            case "METADATA_RELEASE_INSTALLATION" -> "PREFLIGHTED";
            case "INSTALLED_ARTIFACT" -> "INSTALLED";
            case "METADATA_RELEASE" -> "BOUND_ENVIRONMENT";
            default -> throw new IllegalArgumentException("Unexpected release type");
        };
    }

    private static Map<String, Object> releasePayload(String type, long installation, String reference, String reason) {
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("installationId", installation);
        // Numeric-looking canonical digests retain their field-name exemption.
        payload.put("afterDigest", "2".repeat(64));
        if (reference != null) payload.put("executionReference", reference);
        if (type.equals("METADATA_RELEASE_ATTACHMENT")) {
            long version = Long.parseLong(reason.substring(9));
            if (version <= Integer.MAX_VALUE) payload.put("versionNo", (int) version);
            else payload.put("versionNo", version);
        }
        else {
            payload.put("beforeDigest", "1".repeat(64));
            if (reason != null) payload.put("reason", reason);
        }
        return payload;
    }

    private static void validateRelease(String type, Map<String, Object> payload) {
        assertThat(AuditPayloadPolicyGuard.validate(releaseAction(type), type,
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isEqualTo(payload);
    }

}
