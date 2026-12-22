package io.saasforge.bi.domain.semantic;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class BiIanaZoneCatalogTest {

    private static final String EXPECTED_SHA256 =
            "934b06fb67011b823ee3734f0c9c069cffeb6c53f6197c1892c85c9b828993ce";

    @Test
    void frozen2024aCatalogHasExactRawIdentityAndDeterministicRegions() throws IOException {
        byte[] raw = productionBytes();

        assertThat(BiIanaZoneCatalog.VERSION).isEqualTo("2024a");
        assertThat(BiIanaZoneCatalog.EXPECTED_SHA256).isEqualTo(EXPECTED_SHA256);
        assertThat(sha256(raw)).isEqualTo(EXPECTED_SHA256);
        assertThat(raw[raw.length - 1]).isEqualTo((byte) '\n');
        assertThat(new String(raw, StandardCharsets.UTF_8)).doesNotContain("\r");
        assertThat(BiIanaZoneCatalog.zoneIds())
                .hasSize(603)
                .isSorted()
                .doesNotHaveDuplicates()
                .contains("Asia/Hong_Kong", "Europe/London", "America/New_York")
                .doesNotContain(
                        "America/Coyhaique", "+08:00", "GMT+08:00", "UTC+08:00");
    }

    @Test
    void missingResourceFailsRepeatably() {
        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        () -> null, Set.of(), EXPECTED_SHA256),
                "BI IANA zone catalog 2024a resource is missing");
    }

    @Test
    void unreadableResourceFailsRepeatablyWithoutLeakingCause() {
        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        () -> {
                            throw new IOException("secret /private/catalog/path");
                        }, Set.of(), EXPECTED_SHA256),
                "BI IANA zone catalog 2024a cannot be read",
                "secret", "/private/catalog/path");
    }

    @Test
    void checksumMismatchFailsBeforeStructureIsAccepted() {
        byte[] raw = bytes("Asia/Hong_Kong\n");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), Set.of("Asia/Hong_Kong"), "0".repeat(64)),
                "BI IANA zone catalog 2024a checksum mismatch");
    }

    @Test
    void wrongCountFailsRepeatablyAfterChecksumValidation() {
        byte[] raw = bytes("Asia/Hong_Kong\n");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), Set.of("Asia/Hong_Kong"), sha256(raw)),
                "BI IANA zone catalog 2024a must contain exactly 603 region IDs");
    }

    @Test
    void unsortedCatalogFailsRepeatablyAfterChecksumValidation() {
        byte[] raw = bytes("Europe/London\nAsia/Hong_Kong\n");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), Set.of("Asia/Hong_Kong", "Europe/London"), sha256(raw)),
                "BI IANA zone catalog 2024a is not sorted at line 2");
    }

    @Test
    void duplicateCatalogFailsRepeatablyAfterChecksumValidation() {
        byte[] raw = bytes("Asia/Hong_Kong\nAsia/Hong_Kong\n");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), Set.of("Asia/Hong_Kong"), sha256(raw)),
                "BI IANA zone catalog 2024a contains a duplicate at line 2");
    }

    @Test
    void nonRegionCatalogEntryFailsRepeatablyAfterChecksumValidation() {
        byte[] raw = bytes("GMT+08:00\n");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), Set.of("GMT+08:00"), sha256(raw)),
                "BI IANA zone catalog 2024a contains a non-region ID at line 1");
    }

    @Test
    void runtimeMissingFrozenBaselineFailsRepeatably() throws IOException {
        byte[] raw = productionBytes();
        Set<String> runtimeIds = new HashSet<>(Arrays.asList(
                new String(raw, StandardCharsets.UTF_8).split("\n")));
        runtimeIds.remove("Asia/Hong_Kong");

        assertStableFailure(
                () -> BiIanaZoneCatalog.loadZoneIds(
                        stream(raw), runtimeIds, EXPECTED_SHA256),
                "BI IANA zone catalog 2024a Java runtime is missing a frozen baseline region");
    }

    private static BiIanaZoneCatalog.InputStreamSupplier stream(byte[] raw) {
        return () -> new ByteArrayInputStream(raw);
    }

    private static byte[] productionBytes() throws IOException {
        try (InputStream input = BiIanaZoneCatalogTest.class.getResourceAsStream(
                "/io/saasforge/bi/domain/semantic/iana-zone-ids-2024a.txt")) {
            if (input == null) {
                throw new IOException("test catalog resource is missing");
            }
            return input.readAllBytes();
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable in test runtime", exception);
        }
    }

    private static void assertStableFailure(
            Runnable action,
            String expectedMessage,
            String... forbiddenFragments
    ) {
        Throwable first = catchThrowable(action::run);
        Throwable second = catchThrowable(action::run);

        assertThat(first)
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage(expectedMessage)
                .hasNoCause();
        assertThat(second)
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage(expectedMessage)
                .hasNoCause();
        assertThat(second.getMessage()).isEqualTo(first.getMessage());
        assertThat(first.getMessage()).hasSizeLessThanOrEqualTo(120);
        for (String forbiddenFragment : forbiddenFragments) {
            assertThat(first.getMessage()).doesNotContain(forbiddenFragment);
        }
    }
}
