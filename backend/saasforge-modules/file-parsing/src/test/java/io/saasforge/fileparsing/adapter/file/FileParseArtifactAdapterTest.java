package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseArtifactAdapterTest {

    private static final AppContext APP = new AppContext(2L, "platform", "Platform Console", 1L);

    @Test void nativeReadHashesActualBytesWhenStorageHasNoChecksumMetadata() {
        var files=mock(io.saasforge.file.application.FileApplicationService.class);
        var bytes=new byte[]{1,2,3};
        when(files.readInternalContent(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(io.saasforge.file.application.InternalFileExecutionContext.class))).thenReturn(
            new io.saasforge.file.application.InternalFileContent("output","output.json","application/json",3L,null,bytes));
        var adapter=new FileParseArtifactAdapter(files,app->new io.saasforge.security.AppContext(app,"app-"+app,"App",0L));
        var content=adapter.readContent(new io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand(7L,21L,100L,"output",io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE,"native-verify",java.util.Set.of("application/json")));
        assertThat(content.checksumSha256()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
    }

    @Test
    void nativeExecutionOriginsWithPathsAndLongRootCoordinatesUseTheExistingBoundedFileToken() {
        var files=mock(FileApplicationService.class);var adapter=new FileParseArtifactAdapter(files,appContextResolver());
        byte[] bytes="source".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String purpose="flow/root/"+"long-root-coordinate/".repeat(12);
        var expected=new ReadInternalFileContentCommand(7L,"native-1",purpose,Set.of("text/plain"),new ExpectedFileBinding("FILE_PARSE_REQUEST","301","NATIVE_TEXT"));
        var origin=FileParseNativeFileExecution.of(APP,"FILE_PARSE_REQUEST:301:"+purpose);
        when(files.readInternalContent(expected,origin)).thenReturn(new InternalFileContent("native-1","source","text/plain",(long)bytes.length,
                io.saasforge.common.crypto.Sha256Digests.bytes(bytes),bytes));
        var result=adapter.readContent(new ReadFileParseArtifactContentCommand(7L,2L,301L,"native-1",FileParseArtifactRole.NATIVE_TEXT,purpose,Set.of("text/plain")));
        assertThat(result.bytes()).isEqualTo(bytes);assertThat(origin.executionReference()).hasSizeLessThanOrEqualTo(128).doesNotContain("/");
        verify(files).readInternalContent(expected,origin);
    }

    @Test
    void nativeReadAllowsOnlyExplicitFormatsAndKeepsExactFileBinding() {
        Set<String> nativeTypes = Set.of("text/plain", "application/json", "text/csv");
        for (String type : nativeTypes) {
            FileApplicationService files = mock(FileApplicationService.class);
            var adapter = new FileParseArtifactAdapter(files, appContextResolver());
            byte[] bytes = "source".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var expected = new ReadInternalFileContentCommand(7L, "native-1", "native-read", nativeTypes,
                    new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "NATIVE_TEXT"));
            when(files.readInternalContent(expected, executionContext("FILE_PARSE_REQUEST:301:native-read")))
                    .thenReturn(new InternalFileContent("native-1", "original-source", type, (long) bytes.length, "a".repeat(64), bytes));
            var content = adapter.readContent(new ReadFileParseArtifactContentCommand(7L, 2L, 301L, "native-1",
                    FileParseArtifactRole.NATIVE_TEXT, "native-read", nativeTypes));
            assertThat(content.contentType()).isEqualTo(type);
            assertThat(content.bytes()).isEqualTo(bytes);
            verify(files).readInternalContent(expected, executionContext("FILE_PARSE_REQUEST:301:native-read"));
        }
    }

    @Test
    void processingUrlsUseTheVerifiedNativeArtifactRoleInsteadOfBorrowingAnInputBinding() {
        var files=mock(FileApplicationService.class);var adapter=new FileParseArtifactAdapter(files,appContextResolver());
        var expected=new ExpectedFileBinding("FILE_PARSE_REQUEST","301","PREPROCESS_PAGE");
        when(files.describeInternalFile(new DescribeInternalFileCommand(7L,InternalFileReference.fileCode("page-1"),expected,APP)))
                .thenReturn(new InternalFileDescriptor("page-1","private-original.png","image/png",512L,"a".repeat(64)));
        when(files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(7L,"page-1","file-parse-input",Set.of("image/png"),expected),
                executionContext("FILE_PARSE_REQUEST:301:file-parse-input")))
                .thenReturn(new InternalFileProcessingUrl(URI.create("https://files.example.test/page-1"),"private-original.png","image/png",Instant.parse("2026-11-01T00:00:00Z")));
        var resolved=adapter.resolveInput(new ResolveFileParseInputArtifactCommand(7L,2L,301L,"page-1","a".repeat(64),Set.of("image/png"),FileParseArtifactRole.PREPROCESS_PAGE));
        assertThat(resolved.artifactRole()).isEqualTo("PREPROCESS_PAGE");
        assertThat(resolved.processingUrl()).isEqualTo(URI.create("https://files.example.test/page-1"));
        assertThat(resolved.filename()).isEqualTo("internal-page-1.png");
    }

    @Test
    void resolvesInputArtifactThroughFileInternalProcessingApisWithoutLeakingOriginalFilename() {
        FileApplicationService files = mock(FileApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(files, appContextResolver());
        ExpectedFileBinding expectedBinding = new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "INPUT");
        Set<String> allowedContentTypes = Set.of("image/png", "application/pdf");
        String checksum = "a".repeat(64);
        when(files.describeInternalFile(new DescribeInternalFileCommand(
                7L,
                InternalFileReference.fileCode("file-001"),
                expectedBinding
        , APP))).thenReturn(new InternalFileDescriptor("file-001", "customer-passport.png", "image/png", 512L, checksum));
        when(files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                7L,
                "file-001",
                "file-parse-input",
                allowedContentTypes,
                expectedBinding
        ), executionContext("FILE_PARSE_REQUEST:301:file-parse-input"))).thenReturn(new InternalFileProcessingUrl(
                URI.create("https://files.example.test/internal/file-001"),
                "customer-passport.png",
                "image/png",
                Instant.parse("2026-08-23T16:15:00Z")
        ));

        ResolvedFileParseInputArtifact resolved = adapter.resolveInput(new ResolveFileParseInputArtifactCommand(
                7L,
                2L,
                301L,
                "file-001",
                checksum,
                allowedContentTypes
        ));

        assertThat(resolved.fileCode()).isEqualTo("file-001");
        assertThat(resolved.artifactRole()).isEqualTo("INPUT");
        assertThat(resolved.filename()).isEqualTo("internal-file-001.png");
        assertThat(resolved.contentType()).isEqualTo("image/png");
        assertThat(resolved.sizeBytes()).isEqualTo(512L);
        assertThat(resolved.checksumSha256()).isEqualTo(checksum);
        assertThat(resolved.processingUrl()).isEqualTo(URI.create("https://files.example.test/internal/file-001"));
        assertThat(resolved.processingUrlExpiresAt()).isEqualTo(Instant.parse("2026-08-23T16:15:00Z"));
    }

    @Test
    void resolvesOctetStreamZipInputWhenProfileAllowsZip() {
        FileApplicationService files = mock(FileApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(files, appContextResolver());
        ExpectedFileBinding expectedBinding = new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "INPUT");
        Set<String> allowedContentTypes = Set.of("application/zip");
        Set<String> readAllowedContentTypes = Set.of("application/octet-stream", "application/zip");
        String checksum = "a".repeat(64);
        when(files.describeInternalFile(new DescribeInternalFileCommand(
                7L,
                InternalFileReference.fileCode("file-zip"),
                expectedBinding
        , APP))).thenReturn(new InternalFileDescriptor("file-zip", "mixed-input.zip", "application/octet-stream", 512L, checksum));
        when(files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                7L,
                "file-zip",
                "file-parse-input",
                readAllowedContentTypes,
                expectedBinding
        ), executionContext("FILE_PARSE_REQUEST:301:file-parse-input"))).thenReturn(new InternalFileProcessingUrl(
                URI.create("https://files.example.test/internal/file-zip"),
                "mixed-input.zip",
                "application/octet-stream",
                Instant.parse("2026-08-23T16:15:00Z")
        ));

        ResolvedFileParseInputArtifact resolved = adapter.resolveInput(new ResolveFileParseInputArtifactCommand(
                7L,
                2L,
                301L,
                "file-zip",
                checksum,
                allowedContentTypes
        ));

        assertThat(resolved.fileCode()).isEqualTo("file-zip");
        assertThat(resolved.filename()).isEqualTo("internal-file-zip.bin");
        assertThat(resolved.contentType()).isEqualTo("application/octet-stream");
        assertThat(resolved.processingUrl()).isEqualTo(URI.create("https://files.example.test/internal/file-zip"));
    }

    @Test
    void rejectsDigestMismatchBeforeCreatingProcessingUrl() {
        FileApplicationService files = mock(FileApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(files, appContextResolver());
        ExpectedFileBinding expectedBinding = new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "INPUT");
        when(files.describeInternalFile(new DescribeInternalFileCommand(
                7L,
                InternalFileReference.fileCode("file-001"),
                expectedBinding
        , APP))).thenReturn(new InternalFileDescriptor("file-001", "customer-passport.png", "image/png", 512L, "b".repeat(64)));

        assertThatThrownBy(() -> adapter.resolveInput(new ResolveFileParseInputArtifactCommand(
                7L,
                2L,
                301L,
                "file-001",
                "a".repeat(64),
                Set.of("image/png")
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("digest");

        verify(files, never()).createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        7L, "file-001", "file-parse-input", Set.of("image/png"), expectedBinding
                ),
                executionContext("FILE_PARSE_REQUEST:301:file-parse-input")
        );
    }

    @Test
    void readsArtifactContentThroughBoundInternalFileApi() {
        FileApplicationService files = mock(FileApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(files, appContextResolver());
        byte[] bytes = new byte[]{1, 2, 3};
        String checksum = sha256Hex(bytes);
        ExpectedFileBinding expectedBinding = new ExpectedFileBinding(
                "FILE_PARSE_REQUEST",
                "301",
                FileParseArtifactRole.PREPROCESS_PAGE.name()
        );
        Set<String> allowedContentTypes = Set.of("image/png");
        when(files.readInternalContent(new ReadInternalFileContentCommand(
                7L,
                "file-page",
                "file-parse-preprocess-v2",
                allowedContentTypes,
                expectedBinding
        ), executionContext("FILE_PARSE_REQUEST:301:file-parse-preprocess-v2"))).thenReturn(new InternalFileContent(
                "file-page",
                "original-name.png",
                "image/png",
                3L,
                checksum,
                bytes
        ));

        FileParseArtifactContent content = adapter.readContent(new ReadFileParseArtifactContentCommand(
                7L,
                2L,
                301L,
                "file-page",
                FileParseArtifactRole.PREPROCESS_PAGE,
                "file-parse-preprocess-v2",
                allowedContentTypes
        ));

        assertThat(content.fileCode()).isEqualTo("file-page");
        assertThat(content.safeFilename()).isEqualTo("internal-file-page.png");
        assertThat(content.contentType()).isEqualTo("image/png");
        assertThat(content.sizeBytes()).isEqualTo(3L);
        assertThat(content.checksumSha256()).isEqualTo(checksum);
        assertThat(content.bytes()).containsExactly(bytes);
    }

    @Test
    void storesDerivedArtifactThroughInternalArtifactApiWithBindingAndIdempotencyKey() throws IOException {
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(
                files,
                internalArtifacts,
                appContextResolver()
        );
        byte[] bytes = new byte[]{9, 8, 7, 6};
        String checksum = sha256Hex(bytes);
        ExpectedFileBinding expectedBinding = new ExpectedFileBinding(
                "FILE_PARSE_REQUEST",
                "301",
                FileParseArtifactRole.PREPROCESS_PAGE.name()
        );
        when(internalArtifacts.createDirectForExecution(
                org.mockito.ArgumentMatchers.any(CreateInternalArtifactCommand.class)))
                .thenReturn(new InternalFileDescriptor(
                        "file-derived",
                        "internal-file-derived.png",
                        "image/png",
                        4L,
                        checksum
                ));

        StoredFileParseArtifact stored = adapter.storeArtifact(new StoreFileParseArtifactCommand(
                7L,
                2L,
                301L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "image/png",
                bytes,
                "parse-stage-301-page-0"
        ));

        assertThat(stored.fileCode()).isEqualTo("file-derived");
        assertThat(stored.safeFilename()).isEqualTo("internal-file-derived.png");
        assertThat(stored.contentType()).isEqualTo("image/png");
        assertThat(stored.sizeBytes()).isEqualTo(4L);
        assertThat(stored.checksumSha256()).isEqualTo(checksum);
        ArgumentCaptor<CreateInternalArtifactCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateInternalArtifactCommand.class);
        verify(internalArtifacts).createDirectForExecution(commandCaptor.capture());
        CreateInternalArtifactCommand command = commandCaptor.getValue();
        assertThat(command.tenantId()).isEqualTo(7L);
        assertThat(command.targetBinding()).isEqualTo(expectedBinding);
        assertThat(command.contentType()).isEqualTo("image/png");
        assertThat(command.sizeBytes()).isEqualTo(4L);
        assertThat(command.checksumSha256()).isEqualTo(checksum);
        assertThat(command.idempotencyKey()).isEqualTo("parse-stage-301-page-0");
        assertThat(command.appContext()).isEqualTo(APP);
        assertThat(command.content().readAllBytes()).containsExactly(bytes);
    }

    @Test
    void rejectsStoreArtifactWhenInternalArtifactServiceIsUnavailable() {
        FileApplicationService files = mock(FileApplicationService.class);
        FileParseArtifactAdapter adapter = new FileParseArtifactAdapter(files, appContextResolver());

        assertThatThrownBy(() -> adapter.storeArtifact(new StoreFileParseArtifactCommand(
                7L,
                2L,
                301L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "image/png",
                new byte[]{1},
                "parse-stage-301-page-0"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("internal artifact service");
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

    private static AppContextResolver appContextResolver() {
        return appId -> {
            assertThat(appId).isEqualTo(APP.appId());
            return APP;
        };
    }

    private static InternalFileExecutionContext executionContext(String executionReference) {
        return new InternalFileExecutionContext(APP, executionReference);
    }
    @Test
    void passesTheExactOcrOutputProofToTheFileOwner() {
        var files = mock(FileApplicationService.class);
        var artifacts = mock(InternalArtifactApplicationService.class);
        var adapter = new FileParseArtifactAdapter(files, artifacts, appContextResolver());
        var execution = new io.saasforge.fileparsing.core.stage.FileParseStorageProof(
                7L, 2L, 301L, 5L, 601L, 2, Instant.EPOCH,
                new io.saasforge.fileparsing.core.stage.FileParseStorageProof.PreparedStage(701L, 3));
        byte[] bytes = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String digest = sha256Hex(bytes);
        String key = "file-parse-ocr:" + "a".repeat(64);
        var proof = new io.saasforge.fileparsing.core.stage.FileParseStorageProof.OcrOutput(
                execution, 501L, key, bytes.length, digest);
        when(artifacts.createDirectForExecution(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new InternalFileDescriptor("file-ocr", "internal-file-ocr.json", "application/json", (long) bytes.length, digest));

        var stored = adapter.storeArtifact(new StoreFileParseArtifactCommand(7L, 2L, 301L,
                FileParseArtifactRole.OCR_RAW, "application/json", bytes, key, proof));

        var command = ArgumentCaptor.forClass(CreateInternalArtifactCommand.class);
        verify(artifacts).createDirectForExecution(command.capture());
        assertThat(stored.fileCode()).isEqualTo("file-ocr");
        assertThat(command.getValue().executionReference()).isEqualTo("file-parse-request:301");
        assertThat(command.getValue().storagePurpose()).isEqualTo("file-parse-ocr-output");
        assertThat(command.getValue().storageProof()).isSameAs(proof);
    }
}
