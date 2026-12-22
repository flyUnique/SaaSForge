package io.saasforge.fileparsing.adapter.ai;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseAiImageContentResolverTest {

    private static final Instant NOW = Instant.parse("2026-09-17T00:00:00Z");

    @Test
    void keepsSignedUrlsByDefaultWithoutReadingImageBytes() {
        FileApplicationService files = mock(FileApplicationService.class);
        ExecuteFileParseMultimodalAiCommand command = command(11L, 301L, 3);
        when(files.createInternalProcessingUrl(any(), any(InternalFileExecutionContext.class)))
                .thenReturn(new InternalFileProcessingUrl(
                URI.create("https://storage.test/page.png?sign=test"), "page.png", "image/png", NOW.plusSeconds(60)));

        List<AiContentPart> parts = new FileParseAiImageContentResolver(files, new FileParsingProperties.Ai())
                .resolve(command);

        assertThat(parts).extracting(part -> part.url().toString())
                .containsExactly("https://storage.test/page.png?sign=test");
        verify(files).createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                eq(new InternalFileExecutionContext(
                        command.context().appContext(),
                        "FILE_PARSE_REQUEST:301:file-parse-multimodal-ai"
                ))
        );
        verify(files, never()).readInternalContentBounded(any(), any(), anyInt());
    }

    @ParameterizedTest
    @ValueSource(longs = {11L, 12L})
    void inlinesOrderedImagesAndPreservesTrustedAppTenantAndRequestBinding(long appId) {
        FileApplicationService files = mock(FileApplicationService.class);
        ExecuteFileParseMultimodalAiCommand command = command(appId, 300L + appId, 3, 2);
        when(files.readInternalContentBounded(any(), eq(command.context()), anyInt())).thenAnswer(call -> {
            ReadInternalFileContentCommand read = call.getArgument(0);
            byte[] bytes = read.fileCode().equals("page-1") ? new byte[]{1, 2, 3} : new byte[]{4, 5};
            return new InternalFileContent(read.fileCode(), "page.png", "image/png", (long) bytes.length, null, bytes);
        });

        List<AiContentPart> parts = new FileParseAiImageContentResolver(files, inline(4, 5)).resolve(command);

        assertThat(parts).extracting(part -> part.url().toString())
                .containsExactly("data:image/png;base64,AQID", "data:image/png;base64,BAU=");
        ArgumentCaptor<ReadInternalFileContentCommand> reads = ArgumentCaptor.forClass(ReadInternalFileContentCommand.class);
        verify(files, org.mockito.Mockito.times(2)).readInternalContentBounded(reads.capture(), eq(command.context()), anyInt());
        assertThat(reads.getAllValues()).allSatisfy(read -> {
            assertThat(read.tenantId()).isEqualTo(7L);
            assertThat(read.expectedBinding().bizType()).isEqualTo("FILE_PARSE_REQUEST");
            assertThat(read.expectedBinding().bizId()).isEqualTo(Long.toString(300L + appId));
            assertThat(read.expectedBinding().bizRole()).isEqualTo("PREPROCESS_PAGE");
        });
        verify(files).readInternalContentBounded(any(), eq(command.context()), eq(2));
        verify(files, never()).createInternalProcessingUrl(any(CreateInternalFileProcessingUrlCommand.class), any());
    }

    @Test
    void rejectsPerImageAndCombinedMetadataLimitsBeforeReading() {
        FileApplicationService files = mock(FileApplicationService.class);
        var resolver = new FileParseAiImageContentResolver(files, inline(4, 5));

        assertThatThrownBy(() -> resolver.resolve(command(11L, 301L, 5)))
                .isInstanceOf(IllegalStateException.class).hasMessage("FILE_PARSE_AI_IMAGE_TOO_LARGE");
        assertThatThrownBy(() -> resolver.resolve(command(11L, 301L, 3, 3)))
                .isInstanceOf(IllegalStateException.class).hasMessage("FILE_PARSE_AI_IMAGES_TOO_LARGE");
        verifyNoInteractions(files);
    }

    @Test
    void rejectsUnexpectedBytesEvenIfStoredMetadataUnderstatesTheSize() {
        FileApplicationService files = mock(FileApplicationService.class);
        when(files.readInternalContentBounded(any(), any(), anyInt())).thenReturn(
                new InternalFileContent("page-1", "page.png", "image/png", 5L, null, new byte[5]));

        assertThatThrownBy(() -> new FileParseAiImageContentResolver(files, inline(4, 5))
                .resolve(command(11L, 301L, 3)))
                .isInstanceOf(IllegalStateException.class).hasMessage("FILE_PARSE_AI_IMAGE_TOO_LARGE");
    }

    private static FileParsingProperties.Ai inline(int imageBytes, int totalBytes) {
        FileParsingProperties.Ai settings = new FileParsingProperties.Ai();
        settings.setImageTransferMode(FileParsingProperties.ImageTransferMode.INLINE);
        settings.setMaximumInlineImageBytes(imageBytes);
        settings.setMaximumInlineTotalBytes(totalBytes);
        return settings;
    }

    private static ExecuteFileParseMultimodalAiCommand command(Long appId, Long requestId, int... sizes) {
        SecurityContext context = new SecurityContext(new TenantContext(7L, "tenant-7", "TCSP", "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "Operator", "INTERNAL"), Set.of("OPS"), Set.of(), List.of(), "trace");
        var artifacts = new java.util.ArrayList<FileParseArtifact>();
        for (int i = 0; i < sizes.length; i++) {
            artifacts.add(new FileParseArtifact(201L + i, 7L, appId, requestId, 1001L, 6001L,
                    FileParseArtifactRole.PREPROCESS_PAGE, "page-" + (i + 1), "image/png", sizes[i], "checksum",
                    i, Integer.toString(i + 1), 64, 64, true, true, Map.of(), "SYSTEM", null, "stage:preprocess", NOW));
        }
        return new ExecuteFileParseMultimodalAiCommand(context, 7L, appId, requestId, 401L, "test-ai",
                Map.of(), artifacts, new tools.jackson.databind.json.JsonMapper().createObjectNode(), "test-idempotency");
    }
}
