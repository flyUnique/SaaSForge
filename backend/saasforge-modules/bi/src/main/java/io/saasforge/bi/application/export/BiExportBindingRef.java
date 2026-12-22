package io.saasforge.bi.application.export;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

public record BiExportBindingRef(
        Long dashboardVersionId,
        PrincipalType principalType,
        Long principalId,
        Instant expiresAt
) {

    private static final String VERSION = "v1";
    private static final String SEPARATOR = "|";

    public BiExportBindingRef {
        BiContractSupport.requirePositive(dashboardVersionId, "dashboardVersionId");
        Objects.requireNonNull(principalType, "principalType");
        BiContractSupport.requirePositive(principalId, "principalId");
        BiContractSupport.requireInstant(expiresAt, "expiresAt");
    }

    public String encode() {
        String raw = String.join(
                SEPARATOR,
                ownerFields(),
                expiresAt.toString());
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** A prefilter only. Decode each candidate to compare all original owner fields. */
    public String encodedOwnerPrefix() {
        String raw = ownerFields() + SEPARATOR;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                raw.substring(0, raw.length() / 3 * 3).getBytes(StandardCharsets.US_ASCII));
    }

    private String ownerFields() {
        return String.join(SEPARATOR, VERSION, dashboardVersionId.toString(), principalType.name(), principalId.toString());
    }

    public static BiExportBindingRef decode(String encoded) {
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(
                    Objects.requireNonNull(encoded, "encoded"));
            String raw = new String(bytes, StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 5 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported BI export binding reference");
            }
            return new BiExportBindingRef(
                    Long.valueOf(parts[1]),
                    PrincipalType.valueOf(parts[2]),
                    Long.valueOf(parts[3]),
                    Instant.parse(parts[4]));
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("invalid BI export binding reference", exception);
        }
    }
}
