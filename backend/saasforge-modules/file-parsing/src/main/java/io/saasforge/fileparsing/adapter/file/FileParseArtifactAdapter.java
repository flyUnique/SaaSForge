package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactFilenamePolicy;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.security.AppContextResolver;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class FileParseArtifactAdapter implements FileParseArtifactPort {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final String INPUT = "INPUT";
    private static final String INPUT_PROCESSING_PURPOSE = "file-parse-input";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final Set<String> SNIFFABLE_CONTENT_TYPES = Set.of(
            "application/pdf",
            "application/zip",
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private final FileApplicationService fileApplicationService;
    private final InternalArtifactApplicationService internalArtifacts;
    private final InternalArtifactFilenamePolicy filenamePolicy;
    private final AppContextResolver appContextResolver;

    public FileParseArtifactAdapter(
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver
    ) {
        this(fileApplicationService, null, new InternalArtifactFilenamePolicy(), appContextResolver);
    }

    public FileParseArtifactAdapter(
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            AppContextResolver appContextResolver
    ) {
        this(fileApplicationService, internalArtifacts, new InternalArtifactFilenamePolicy(), appContextResolver);
    }

    FileParseArtifactAdapter(
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            InternalArtifactFilenamePolicy filenamePolicy,
            AppContextResolver appContextResolver
    ) {
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
        this.internalArtifacts = internalArtifacts;
        this.filenamePolicy = Objects.requireNonNull(filenamePolicy, "filenamePolicy must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        ExpectedFileBinding expectedBinding = binding(command.requestId(),command.artifactRole());
        Set<String> allowedContentTypes = canonicalAllowedContentTypes(command.allowedContentTypes());
        InternalFileDescriptor descriptor = fileApplicationService.describeInternalFile(new DescribeInternalFileCommand(
                command.tenantId(),
                InternalFileReference.fileCode(command.fileCode()),
                expectedBinding
        , appContextResolver.requireAppContext(command.sourceAppId())));
        requireSameFileCode(command, descriptor);
        requireSameDigest(command, descriptor);
        String contentType = canonicalContentType(descriptor.contentType());
        if (!isAllowedOrSniffableGeneric(contentType, allowedContentTypes)) {
            throw new IllegalArgumentException("input content type is not allowed by profile");
        }
        Set<String> processingAllowedContentTypes = processingAllowedContentTypes(contentType, allowedContentTypes);
        InternalFileProcessingUrl processingUrl = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        command.tenantId(),
                        descriptor.fileCode(),
                        INPUT_PROCESSING_PURPOSE,
                        processingAllowedContentTypes,
                        expectedBinding,
                        command.expiresNoLaterThan()
                ),
                executionContext(command.sourceAppId(), command.requestId(), INPUT_PROCESSING_PURPOSE, command.storageProof(),
                        command.fileCode(), command.artifactRole(), FileParseStorageProof.Access.INITIAL_INPUT)
        );
        String processingContentType = canonicalContentType(processingUrl.contentType());
        if (!contentType.equals(processingContentType)) {
            throw new IllegalStateException("file processing URL content type does not match descriptor");
        }
        return new ResolvedFileParseInputArtifact(
                descriptor.fileCode(),
                command.artifactRole().name(),
                filenamePolicy.filename(descriptor.fileCode(), contentType),
                contentType,
                descriptor.sizeBytes(),
                descriptor.checksumSha256(),
                processingUrl.url(),
                processingUrl.expiresAt()
        );
    }

    @Override
    public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Set<String> allowedContentTypes = canonicalAllowedContentTypes(command.allowedContentTypes());
        var app = appContextResolver.requireAppContext(command.sourceAppId());
        var preprocess = command.preprocessProof();
        var execution = preprocess == null
                ? FileParseNativeFileExecution.of(app, FILE_PARSE_REQUEST + ":" + command.requestId() + ":" + command.purpose(),
                        command.storageProof(), command.fileCode(), command.artifactRole().name(), readAccess(command), command.artifactId())
                : new InternalFileExecutionContext(app, preprocess.execution().reference(), preprocess);
        InternalFileContent content = fileApplicationService.readInternalContent(
                new ReadInternalFileContentCommand(
                        command.tenantId(),
                        command.fileCode(),
                        command.purpose(),
                        allowedContentTypes,
                        binding(command.requestId(), command.artifactRole())
                ),
                execution
        );
        byte[] bytes=content.bytes();
        if(!command.fileCode().equals(content.fileCode()) || bytes.length!=content.sizeBytes())
            throw new IllegalStateException("stored file content identity or size differs");
        return new FileParseArtifactContent(
                content.fileCode(),
                filenamePolicy.filename(content.fileCode(), content.contentType()),
                canonicalContentType(content.contentType()),
                content.sizeBytes(),
                sha256Hex(bytes),
                bytes
        );
    }

    private static FileParseStorageProof.Access readAccess(ReadFileParseArtifactContentCommand command) {
        if (command.artifactRole() == FileParseArtifactRole.OCR_RAW) return FileParseStorageProof.Access.OCR_RAW_REUSE;
        if (command.artifactId() != null) return FileParseStorageProof.Access.OCR_PROFILE_REUSE;
        return FileParseStorageProof.Access.VALIDATE_INPUT;
    }

    @Override
    public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (internalArtifacts == null) {
            throw new IllegalStateException("internal artifact service is required to store file parse artifacts");
        }
        byte[] bytes = command.bytes();
        String contentType = canonicalContentType(command.contentType());
        String checksum = sha256Hex(bytes);
        var proof = command.storageProof();
        InternalFileDescriptor descriptor = internalArtifacts.createDirectForExecution(new CreateInternalArtifactCommand(
                command.tenantId(),
                binding(command.requestId(), command.artifactRole()),
                contentType,
                bytes.length,
                checksum,
                new ByteArrayInputStream(bytes),
                command.idempotencyKey(),
                appContextResolver.requireAppContext(command.sourceAppId()),
                "file-parse-request:" + command.requestId(),
                proof, proof == null ? null : proof.purpose()
        ));
        requireStoredDescriptorMatches(command, descriptor, contentType, bytes.length, checksum);
        return new StoredFileParseArtifact(
                descriptor.fileCode(),
                requireSafeFilename(descriptor.filename()),
                descriptor.contentType(),
                descriptor.sizeBytes(),
                descriptor.checksumSha256()
        );
    }

    @Override
    public boolean supportsFormalAiOutput() {
        return internalArtifacts != null && fileApplicationService.usesScopedStorageDispatch();
    }

    @Override
    public StoredFileParseArtifact storeFormalAiOutput(StoreFileParseArtifactCommand command,
            java.util.function.Consumer<StoredFileParseArtifact> publish) {
        if (!supportsFormalAiOutput() || !(command.storageProof() instanceof io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput proof)) {
            throw new IllegalStateException("Formal AI output authority is unavailable");
        }
        byte[] bytes = command.bytes();
        String checksum = sha256Hex(bytes);
        var contentType = canonicalContentType(command.contentType());
        var create = new CreateInternalArtifactCommand(command.tenantId(), binding(command.requestId(), command.artifactRole()),
                contentType, bytes.length, checksum, new ByteArrayInputStream(bytes), command.idempotencyKey(),
                appContextResolver.requireAppContext(command.sourceAppId()), "file-parse-request:" + command.requestId(), proof, proof.purpose());
        var result = internalArtifacts.createOwnedDirectAndPublish(create,
                descriptor -> publish.accept(verifyFormalAiDescriptor(command, descriptor, contentType, bytes.length, checksum)));
        return verifyFormalAiDescriptor(command, result, contentType, bytes.length, checksum);
    }

    private StoredFileParseArtifact verifyFormalAiDescriptor(StoreFileParseArtifactCommand command, InternalFileDescriptor descriptor,
            String contentType, int size, String checksum) {
        requireStoredDescriptorMatches(command, descriptor, contentType, size, checksum);
        return new StoredFileParseArtifact(descriptor.fileCode(), requireSafeFilename(descriptor.filename()), descriptor.contentType(),
                descriptor.sizeBytes(), descriptor.checksumSha256());
    }

    private static ExpectedFileBinding inputBinding(Long requestId) {
        return new ExpectedFileBinding(FILE_PARSE_REQUEST, requestId.toString(), INPUT);
    }

    private InternalFileExecutionContext executionContext(Long sourceAppId, Long requestId, String purpose, FileParseStorageProof proof,
            String fileCode, FileParseArtifactRole role, FileParseStorageProof.Access access) {
        return FileParseNativeFileExecution.of(
                appContextResolver.requireAppContext(sourceAppId),
                FILE_PARSE_REQUEST + ":" + requestId + ":" + purpose,
                proof, fileCode, role.name(), access
        );
    }

    private static ExpectedFileBinding binding(Long requestId, FileParseArtifactRole artifactRole) {
        return new ExpectedFileBinding(FILE_PARSE_REQUEST, requestId.toString(), artifactRole.name());
    }

    private Set<String> canonicalAllowedContentTypes(Set<String> contentTypes) {
        return contentTypes.stream()
                .map(this::canonicalContentType)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isAllowedOrSniffableGeneric(String contentType, Set<String> allowedContentTypes) {
        if (allowedContentTypes.isEmpty() || allowedContentTypes.contains(contentType)) {
            return true;
        }
        return OCTET_STREAM.equals(contentType)
                && allowedContentTypes.stream().anyMatch(SNIFFABLE_CONTENT_TYPES::contains);
    }

    private static Set<String> processingAllowedContentTypes(String contentType, Set<String> allowedContentTypes) {
        if (allowedContentTypes.isEmpty()) {
            return Set.of(contentType);
        }
        if (!OCTET_STREAM.equals(contentType)) {
            return allowedContentTypes;
        }
        java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>(allowedContentTypes);
        values.add(contentType);
        return Set.copyOf(values);
    }

    private String canonicalContentType(String value) {
        return filenamePolicy.canonicalMimeType(value).toLowerCase(Locale.ROOT);
    }

    private static void requireSameFileCode(
            ResolveFileParseInputArtifactCommand command,
            InternalFileDescriptor descriptor
    ) {
        if (!command.fileCode().equals(descriptor.fileCode())) {
            throw new IllegalStateException("resolved input fileCode does not match command");
        }
    }

    private static void requireSameDigest(
            ResolveFileParseInputArtifactCommand command,
            InternalFileDescriptor descriptor
    ) {
        if (!command.inputDigest().equals(descriptor.checksumSha256())) {
            throw new IllegalStateException("resolved input digest does not match command");
        }
    }

    private static void requireStoredDescriptorMatches(
            StoreFileParseArtifactCommand command,
            InternalFileDescriptor descriptor,
            String contentType,
            long sizeBytes,
            String checksum
    ) {
        Objects.requireNonNull(descriptor, "stored artifact descriptor must not be null");
        if (!contentType.equals(descriptor.contentType())
                || descriptor.sizeBytes() != sizeBytes
                || !checksum.equalsIgnoreCase(descriptor.checksumSha256())) {
            throw new IllegalStateException("stored file parse artifact metadata conflicts");
        }
        if (descriptor.fileCode() == null || descriptor.fileCode().isBlank()) {
            throw new IllegalStateException("stored file parse artifact fileCode is blank: " + command.artifactRole());
        }
    }

    private static String requireSafeFilename(String filename) {
        if (filename == null
                || filename.isBlank()
                || filename.contains("/")
                || filename.contains("\\")
                || filename.contains("..")) {
            throw new IllegalStateException("stored file parse artifact filename is not safe");
        }
        return filename;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
