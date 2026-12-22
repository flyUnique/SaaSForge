package io.saasforge.file.application;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class FileObjectKeyFactoryTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-08-05T04:00:00Z"),
            ZoneId.of("Asia/Shanghai")
    );

    @Test
    void usesFileCodeAsObjectFilenameWithNormalizedExtension() {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("dev/{tenantCode}");
        FileObjectKeyFactory factory = new FileObjectKeyFactory(properties, FIXED_CLOCK);

        String objectKey = factory.objectKey("platform-default", "file_01jzabcdef", "Passport.PDF");

        assertThat(objectKey).isEqualTo("dev/platform-default/file_01jzabcdef.pdf");
    }

    @Test
    void resolvesDatePlaceholdersInAsiaShanghai() {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("{tenantCode}/{yyyy}/{MM}/{dd}");
        FileObjectKeyFactory factory = new FileObjectKeyFactory(properties, FIXED_CLOCK);

        String objectKey = factory.objectKey("admin", "file_01jzabcdef", "Passport.PDF");

        assertThat(objectKey).isEqualTo("admin/2026/08/05/file_01jzabcdef.pdf");
    }

    @Test
    void canUseBareFileCodeWhenPrefixIsBlank() {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("");
        FileObjectKeyFactory factory = new FileObjectKeyFactory(properties, FIXED_CLOCK);

        String objectKey = factory.objectKey("platform-default", "file_01jzabcdef", "png");

        assertThat(objectKey).isEqualTo("file_01jzabcdef.png");
    }
}
