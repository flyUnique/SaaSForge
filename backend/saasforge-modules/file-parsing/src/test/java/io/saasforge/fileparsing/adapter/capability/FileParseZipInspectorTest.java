package io.saasforge.fileparsing.adapter.capability;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseZipInspectorTest {

    private final FileParseZipInspector inspector = new FileParseZipInspector();

    @Test
    void nativeMembersRequireValidatedContentAndRetainArchiveOrder() {
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("data/document.json", "{\"name\":\"one\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        members.put("data/rows.csv", "name,value\nalpha,001\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        members.put("data/note.txt", "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var nativePolicy = new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(5, 4096, 8192, 0,
                Set.of("text/plain", "text/csv", "application/json"));
        assertThat(inspector.inspect(zipBytes(members), nativePolicy).members()).extracting(member -> member.contentType())
                .containsExactly("application/json", "text/csv", "text/plain");
        assertThatThrownBy(() -> inspector.inspect(zipBytes(Map.of("fake.json", "not-json".getBytes())), nativePolicy))
                .isInstanceOf(FileParseInputRejectedException.class).hasMessageContaining("NATIVE_INVALID");
    }

    @Test
    void rejectsUnsafeArchiveMemberPath() {
        byte[] zip = zipBytes(Map.of("../secret.png", pngBytes(10, 10)));

        assertThatThrownBy(() -> inspector.inspect(zip, policy()))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_UNSAFE_PATH");
    }

    @Test
    void rejectsTooManyMembers() {
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("a.png", pngBytes(10, 10));
        members.put("b.png", pngBytes(10, 10));

        assertThatThrownBy(() -> inspector.inspect(zipBytes(members), new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(
                1,
                1024,
                2048,
                0,
                Set.of("image/png")
        )))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_TOO_MANY_MEMBERS");
    }

    @Test
    void rejectsSingleMemberTooLarge() {
        byte[] png = pngBytes(40, 40);

        assertThatThrownBy(() -> inspector.inspect(zipBytes(Map.of("large.png", png)),
                new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(5, png.length - 1L, 2048, 0, Set.of("image/png"))))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_MEMBER_TOO_LARGE");
    }

    @Test
    void rejectsTotalExpandedSizeExceeded() {
        byte[] first = pngBytes(40, 40);
        byte[] second = pngBytes(41, 40);
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("a.png", first);
        members.put("b.png", second);

        assertThatThrownBy(() -> inspector.inspect(zipBytes(members), new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(
                5,
                4096,
                first.length + second.length - 1L,
                0,
                Set.of("image/png")
        )))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_TOTAL_SIZE_EXCEEDED");
    }

    @Test
    void rejectsNestedArchiveDepthExceeded() {
        byte[] nested = zipBytes(Map.of("inside.png", pngBytes(10, 10)));

        assertThatThrownBy(() -> inspector.inspect(zipBytes(Map.of("nested.zip", nested)),
                new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(5, 4096, 8192, 0, Set.of("application/zip", "image/png"))))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_NESTED_DEPTH_EXCEEDED");
    }

    @Test
    void rejectsUnsupportedMemberContentType() {
        assertThatThrownBy(() -> inspector.inspect(zipBytes(Map.of("notes.txt", "hello".getBytes())),
                policy()))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_UNSUPPORTED_MEMBER_TYPE");
    }

    @Test
    void ignoresCommonArchiveMetadataMembers() {
        byte[] png = pngBytes(20, 10);
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("__MACOSX/._page.png", "metadata".getBytes());
        members.put(".DS_Store", "metadata".getBytes());
        members.put("docs/page.png", png);

        io.saasforge.fileparsing.port.FileParseArchiveInspector.Inspection inspection =
                inspector.inspect(zipBytes(members), policy());

        assertThat(inspection.members()).singleElement().satisfies(member -> {
            assertThat(member.safePath()).isEqualTo("docs/page.png");
            assertThat(member.contentType()).isEqualTo("image/png");
            assertThat(member.memberOrder()).isZero();
        });
    }

    @Test
    void returnsSafeMemberMetadataWithoutTrustingArchivePathAsStoragePath() {
        byte[] png = pngBytes(20, 10);

        io.saasforge.fileparsing.port.FileParseArchiveInspector.Inspection inspection =
                inspector.inspect(zipBytes(Map.of("docs/page.png", png)), policy());

        assertThat(inspection.members()).singleElement().satisfies(member -> {
            assertThat(member.safePath()).isEqualTo("docs/page.png");
            assertThat(member.safeFilename()).isEqualTo("page.png");
            assertThat(member.contentType()).isEqualTo("image/png");
            assertThat(member.sizeBytes()).isEqualTo(png.length);
            assertThat(member.checksumSha256()).hasSize(64);
            assertThat(member.bytes()).containsExactly(png);
        });
    }

    private static io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy policy() {
        return new io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy(
                5,
                1024,
                2048,
                0,
                Set.of("image/png", "application/pdf")
        );
    }

    private static byte[] zipBytes(Map<String, byte[]> members) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(output)) {
                for (Map.Entry<String, byte[]> member : members.entrySet()) {
                    zip.putNextEntry(new ZipEntry(member.getKey()));
                    zip.write(member.getValue());
                    zip.closeEntry();
                }
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static byte[] pngBytes(int width, int height) {
        try {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }
}
