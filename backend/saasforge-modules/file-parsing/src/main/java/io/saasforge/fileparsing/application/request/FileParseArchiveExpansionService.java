package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseArchiveInspector;
import io.saasforge.fileparsing.port.FileParseSourceInputContent;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.fileparsing.port.ReadFileParseSourceInputContentCommand;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class FileParseArchiveExpansionService {

    private static final String ARCHIVE_READ_PURPOSE = "file-parse-archive-input";
    private static final String ARCHIVE_MEMBER_IDEMPOTENCY_PREFIX = "file-parse-archive-member";

    private final FileParseInputBindingPort inputBindingPort;
    private final FileParseArchiveInspector archiveInspector;
    private final FileParsingProperties properties;

    public FileParseArchiveExpansionService(
            FileParseInputBindingPort inputBindingPort,
            FileParseArchiveInspector archiveInspector,
            FileParsingProperties properties
    ) {
        this.inputBindingPort = Objects.requireNonNull(inputBindingPort, "inputBindingPort must not be null");
        this.archiveInspector = Objects.requireNonNull(archiveInspector, "archiveInspector must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public List<ExpandedArchiveInput> expand(ArchiveExpansionCommand command) {
        ArchiveExpansionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        return inspect(requiredCommand).stream()
                .map(member -> materialize(new ArchiveMaterializationCommand(
                        requiredCommand.context(),
                        requiredCommand.fileCode(),
                        requiredCommand.sourceBinding(),
                        member
                )))
                .toList();
    }

    public List<InspectedArchiveInput> inspect(ArchiveExpansionCommand command) {
        ArchiveExpansionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        FileParseSourceInputContent content = inputBindingPort.readSourceInputContent(
                new ReadFileParseSourceInputContentCommand(
                        requiredCommand.context().tenantId(),
                        requiredCommand.context().appId(),
                        requiredCommand.fileCode(),
                        requiredCommand.sourceBinding(),
                        ARCHIVE_READ_PURPOSE,
                        Set.of("application/zip", "application/octet-stream")
                )
        );
        FileParseArchiveInspector.Inspection inspection = archiveInspector.inspect(content.bytes(), zipPolicy());
        List<InspectedArchiveInput> inspected = new ArrayList<>();
        int itemOrder = requiredCommand.firstItemOrder();
        for (FileParseArchiveInspector.Member member : inspection.members()) {
            inspected.add(new InspectedArchiveInput(
                    member.safePath(), member.safeFilename(), member.contentType(), member.sizeBytes(),
                    member.checksumSha256(), member.bytes(), member.memberOrder(), itemOrder++
            ));
        }
        return List.copyOf(inspected);
    }

    public ExpandedArchiveInput materialize(ArchiveMaterializationCommand command) {
        ArchiveMaterializationCommand required = Objects.requireNonNull(command, "command must not be null");
        InspectedArchiveInput member = required.member();
        FileParseSourceInputDescriptor descriptor = inputBindingPort.createSourceInput(
                new CreateFileParseSourceInputCommand(
                        required.context(),
                        required.sourceBinding(),
                        member.safeFilename(),
                        member.contentType(),
                        member.sizeBytes(),
                        member.checksumSha256(),
                        memberIdempotencyKey(required.fileCode(), member),
                        member.bytes()
                )
        );
        return new ExpandedArchiveInput(
                descriptor.fileCode(), descriptor.safeFilename(), descriptor.contentType(), descriptor.sizeBytes(),
                descriptor.checksumSha256(), member.safePath(), member.itemOrder()
        );
    }

    private FileParseArchiveInspector.Policy zipPolicy() {
        FileParsingProperties.Preprocess preprocess = properties.getPreprocess();
        return new FileParseArchiveInspector.Policy(
                preprocess.getMaxArchiveMembers(),
                preprocess.getMaxArchiveMemberBytes(),
                preprocess.getMaxArchiveTotalBytes(),
                preprocess.getMaxArchiveDepth(),
                preprocess.getAllowedArchiveMemberContentTypes()
        );
    }

    private static String memberIdempotencyKey(String sourceFileCode, InspectedArchiveInput member) {
        return ARCHIVE_MEMBER_IDEMPOTENCY_PREFIX + ":" + sourceFileCode + ":" + member.memberOrder()
                + ":" + member.checksumSha256();
    }

    public record ArchiveMaterializationCommand(
            SecurityContext context,
            String fileCode,
            FileParseSourceBinding sourceBinding,
            InspectedArchiveInput member
    ) {
        public ArchiveMaterializationCommand {
            context = Objects.requireNonNull(context, "context must not be null");
            fileCode = requireText(fileCode, "fileCode");
            sourceBinding = Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
            member = Objects.requireNonNull(member, "member must not be null");
        }
    }

    public record InspectedArchiveInput(
            String safePath,
            String safeFilename,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            byte[] bytes,
            int memberOrder,
            int itemOrder
    ) {
        public InspectedArchiveInput {
            safePath = requireText(safePath, "safePath");
            safeFilename = requireText(safeFilename, "safeFilename");
            contentType = requireText(contentType, "contentType");
            checksumSha256 = requireText(checksumSha256, "checksumSha256");
            bytes = java.util.Arrays.copyOf(Objects.requireNonNull(bytes, "bytes must not be null"), bytes.length);
            if (sizeBytes < 0 || memberOrder < 0 || itemOrder < 0) {
                throw new IllegalArgumentException("archive member numbers must not be negative");
            }
        }

        @Override
        public byte[] bytes() {
            return java.util.Arrays.copyOf(bytes, bytes.length);
        }
    }

    public record ArchiveExpansionCommand(
            SecurityContext context,
            String fileCode,
            FileParseSourceBinding sourceBinding,
            int firstItemOrder
    ) {

        public ArchiveExpansionCommand {
            context = Objects.requireNonNull(context, "context must not be null");
            fileCode = requireText(fileCode, "fileCode");
            sourceBinding = Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
            if (firstItemOrder < 0) {
                throw new IllegalArgumentException("firstItemOrder must not be negative");
            }
        }
    }

    public record ExpandedArchiveInput(
            String fileCode,
            String safeFilename,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            String memberPathSafe,
            int itemOrder
    ) {

        public ExpandedArchiveInput {
            fileCode = requireText(fileCode, "fileCode");
            safeFilename = requireText(safeFilename, "safeFilename");
            contentType = requireText(contentType, "contentType");
            checksumSha256 = requireText(checksumSha256, "checksumSha256");
            memberPathSafe = requireText(memberPathSafe, "memberPathSafe");
            if (sizeBytes < 0 || itemOrder < 0) {
                throw new IllegalArgumentException("sizeBytes and itemOrder must not be negative");
            }
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
