package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.port.AttachFileParseInputBindingCommand;
import io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseSourceInputContent;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.fileparsing.port.ReadFileParseSourceInputContentCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseArchiveExpansionServiceTest {

    private static final String ZIP_DIGEST =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void expandsZipMembersIntoStoredSourceInputs() {
        byte[] firstPng = pngBytes();
        byte[] secondPng = pngBytes();
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("receipts/a.png", firstPng);
        members.put("receipts/b.png", secondPng);
        byte[] zip = zipBytes(members);
        FakeInputBindingPort inputBindingPort = new FakeInputBindingPort(zip);
        FileParseArchiveExpansionService service = service(inputBindingPort);

        List<FileParseArchiveExpansionService.ExpandedArchiveInput> expanded = service.expand(
                new FileParseArchiveExpansionService.ArchiveExpansionCommand(
                        context(),
                        "zip-file",
                        sourceBinding(),
                        0
                )
        );

        assertThat(expanded)
                .extracting(FileParseArchiveExpansionService.ExpandedArchiveInput::memberPathSafe)
                .containsExactly("receipts/a.png", "receipts/b.png");
        assertThat(expanded)
                .extracting(FileParseArchiveExpansionService.ExpandedArchiveInput::contentType)
                .containsExactly("image/png", "image/png");
        assertThat(expanded)
                .extracting(FileParseArchiveExpansionService.ExpandedArchiveInput::itemOrder)
                .containsExactly(0, 1);
        assertThat(inputBindingPort.createdCommands).hasSize(2);
        assertThat(inputBindingPort.createdCommands)
                .extracting(CreateFileParseSourceInputCommand::sourceBinding)
                .containsExactly(sourceBinding(), sourceBinding());
    }

    @Test
    void ignoresArchiveMetadataMembersWhenCreatingSourceInputs() {
        byte[] png = pngBytes();
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("__MACOSX/._receipt.png", "metadata".getBytes());
        members.put(".DS_Store", "metadata".getBytes());
        members.put("receipts/receipt.png", png);
        byte[] zip = zipBytes(members);
        FakeInputBindingPort inputBindingPort = new FakeInputBindingPort(zip);
        FileParseArchiveExpansionService service = service(inputBindingPort);

        List<FileParseArchiveExpansionService.ExpandedArchiveInput> expanded = service.expand(
                new FileParseArchiveExpansionService.ArchiveExpansionCommand(
                        context(),
                        "zip-file",
                        sourceBinding(),
                        3
                )
        );

        assertThat(expanded).singleElement().satisfies(input -> {
            assertThat(input.memberPathSafe()).isEqualTo("receipts/receipt.png");
            assertThat(input.itemOrder()).isEqualTo(3);
        });
        assertThat(inputBindingPort.createdCommands).singleElement().satisfies(command ->
                assertThat(command.safeFilename()).isEqualTo("receipt.png"));
    }

    @Test
    void rejectsUnsafeArchiveMemberPathBeforeCreatingSourceInputs() {
        byte[] zip = zipBytes(Map.of("../secret.png", pngBytes()));
        FakeInputBindingPort inputBindingPort = new FakeInputBindingPort(zip);
        FileParseArchiveExpansionService service = service(inputBindingPort);

        assertThatThrownBy(() -> service.expand(new FileParseArchiveExpansionService.ArchiveExpansionCommand(
                context(),
                "zip-file",
                sourceBinding(),
                0
        )))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_UNSAFE_PATH");
        assertThat(inputBindingPort.createdCommands).isEmpty();
    }

    @Test
    void rejectsMemberPathsThatCollideAfterNormalizationBeforeCreatingSourceInputs() {
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("receipts/a.png", pngBytes());
        members.put("receipts\\a.png", pngBytes());
        byte[] zip = zipBytes(members);
        FakeInputBindingPort inputBindingPort = new FakeInputBindingPort(zip);
        FileParseArchiveExpansionService service = service(inputBindingPort);

        assertThatThrownBy(() -> service.expand(new FileParseArchiveExpansionService.ArchiveExpansionCommand(
                context(),
                "zip-file",
                sourceBinding(),
                0
        )))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_ARCHIVE_DUPLICATE_MEMBER");
        assertThat(inputBindingPort.createdCommands).isEmpty();
    }

    private static FileParseArchiveExpansionService service(FakeInputBindingPort inputBindingPort) {
        return new FileParseArchiveExpansionService(
                inputBindingPort,
                new FileParseZipInspector(),
                new FileParsingProperties()
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 0L),
                new AppContext(2L, "app-b", "Secondary App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("file-parse:submit"),
                List.of(),
                "trace-1"
        ).withSessionId(601L);
    }

    private static FileParseSourceBinding sourceBinding() {
        return new FileParseSourceBinding("SECONDARY_APP_ACCOUNTING_BOOK", "4001", "INVOICE_SOURCE");
    }

    private static byte[] pngBytes() {
        return new byte[] {
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x00
        };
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
            throw new IllegalStateException(exception);
        }
    }

    private static final class FakeInputBindingPort implements FileParseInputBindingPort {
        private final byte[] zip;
        private final List<CreateFileParseSourceInputCommand> createdCommands = new ArrayList<>();

        private FakeInputBindingPort(byte[] zip) {
            this.zip = zip;
        }

        @Override
        public FileParseSourceInputDescriptor describeSourceInput(DescribeFileParseSourceInputCommand command) {
            return new FileParseSourceInputDescriptor(
                    command.fileCode(),
                    "bundle.zip",
                    "application/zip",
                    zip.length,
                    ZIP_DIGEST
            );
        }

        @Override
        public FileParseSourceInputContent readSourceInputContent(ReadFileParseSourceInputContentCommand command) {
            return new FileParseSourceInputContent(
                    command.fileCode(),
                    "bundle.zip",
                    "application/zip",
                    zip.length,
                    ZIP_DIGEST,
                    zip
            );
        }

        @Override
        public FileParseSourceInputDescriptor createSourceInput(CreateFileParseSourceInputCommand command) {
            createdCommands.add(command);
            return new FileParseSourceInputDescriptor(
                    "member-" + createdCommands.size(),
                    command.safeFilename(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256()
            );
        }

        @Override
        public void attachProcessingInput(AttachFileParseInputBindingCommand command) {
        }
    }
}
