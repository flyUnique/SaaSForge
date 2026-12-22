package io.saasforge.fileparsing.config;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingPropertiesTest {

    @Test
    void defaultsToDisabledWithConservativeProcessingLimits() {
        FileParsingProperties properties = new FileParsingProperties();

        assertThat(properties.getMaxInputBytes()).isEqualTo(50L * 1024 * 1024);
        assertThat(properties.getMaxPages()).isEqualTo(200);
        assertThat(properties.getMaxPixelsPerPage()).isEqualTo(40_000_000L);
        assertThat(properties.getRequestTimeout()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.getStageMaxAttempts()).isEqualTo(3);
        assertThat(properties.getMaxPageSize()).isEqualTo(100);
        assertThat(properties.getMaxSafeReceiptPayloadBytes()).isEqualTo(16 * 1024);
        assertThat(properties.getIntermediateRetention()).isEqualTo(Duration.ofDays(7));
        assertThat(properties.getExecution().isVirtualThreadsEnabled()).isTrue();
        assertThat(properties.getExecution().getMaxConcurrentJobs()).isEqualTo(16);
        assertThat(properties.getExecution().getMaxConcurrentJobsPerTenant()).isEqualTo(8);
        assertThat(properties.getExecution().getMaxConcurrentAiCalls()).isEqualTo(12);
        assertThat(properties.getExecution().getMaxConcurrentAiCallsPerTenant()).isEqualTo(4);
        assertThat(properties.getExecution().getMaxConcurrentPdfRenders()).isEqualTo(4);
        assertThat(properties.getExecution().getThreadNamePrefix()).isEqualTo("file-parse-virtual-");
        assertThat(properties.getRemoteDispatch().isEnabled()).isTrue();
        assertThat(properties.getRemoteDispatch().getTriggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(properties.getRemoteDispatch().getMaxAttempts()).isEqualTo(3);
        assertThat(properties.getRemoteDispatch().getTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.getPreprocess().isLocalPdfRenderingEnabled()).isFalse();
        assertThat(properties.getPreprocess().getLocalPdfRenderDpi()).isEqualTo(96);
        assertThat(properties.getPreprocess().getLocalPdfRenderTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getPreprocess().getMaxArchiveMembers()).isEqualTo(50);
        assertThat(properties.getPreprocess().getMaxArchiveMemberBytes()).isEqualTo(20L * 1024 * 1024);
        assertThat(properties.getPreprocess().getMaxArchiveTotalBytes()).isEqualTo(20L * 1024 * 1024);
        assertThat(properties.getPreprocess().getMaxArchiveDepth()).isZero();
        assertThat(properties.getPreprocess().getMaxImageSourcePixels()).isEqualTo(40_000_000L);
        assertThat(properties.getPreprocess().getAllowedArchiveMemberContentTypes())
                .containsExactlyInAnyOrder("application/pdf", "image/jpeg", "image/png", "image/webp",
                        "text/plain", "application/json", "text/csv");
        assertThat(properties.getAi().getRequestTimeout()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void rejectsProcessingLimitAboveHardCeilings() {
        FileParsingProperties properties = validEnabledProperties();
        properties.setMaxInputBytes(FileParsingProperties.MAX_INPUT_BYTES_CEILING + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxInputBytes");

        properties = validEnabledProperties();
        properties.setMaxPages(FileParsingProperties.MAX_PAGES_CEILING + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxPages");

        properties = validEnabledProperties();
        properties.setMaxPixelsPerPage(40_000_001L);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxPixelsPerPage");

        properties = validEnabledProperties();
        properties.setRequestTimeout(Duration.ofMinutes(15).plusMillis(1));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requestTimeout");

        properties = validEnabledProperties();
        properties.setStageMaxAttempts(4);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stageMaxAttempts");

        properties = validEnabledProperties();
        properties.setMaxPageSize(101);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxPageSize");

        properties = validEnabledProperties();
        properties.setMaxSafeReceiptPayloadBytes(16 * 1024 + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxSafeReceiptPayloadBytes");

        properties = validEnabledProperties();
        properties.getRemoteDispatch().setMaxAttempts(FileParsingProperties.REMOTE_DISPATCH_MAX_ATTEMPTS_CEILING + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remoteDispatch.maxAttempts");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxArchiveMembers(FileParsingProperties.PREPROCESS_MAX_ARCHIVE_MEMBERS_CEILING + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxArchiveMembers");

        properties = validEnabledProperties();
        properties.getPreprocess().setLocalPdfRenderDpi(FileParsingProperties.PREPROCESS_LOCAL_PDF_RENDER_DPI_CEILING + 1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.localPdfRenderDpi");

        properties = validEnabledProperties();
        properties.getPreprocess().setLocalPdfRenderTimeout(
                FileParsingProperties.PREPROCESS_LOCAL_PDF_RENDER_TIMEOUT_CEILING.plusMillis(1)
        );
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.localPdfRenderTimeout");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxImageSourcePixels(
                FileParsingProperties.PREPROCESS_MAX_IMAGE_SOURCE_PIXELS_CEILING + 1
        );
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxImageSourcePixels");
    }

    @Test
    void rejectsUnsafeInlineImageLimits() {
        FileParsingProperties properties = validEnabledProperties();
        properties.getAi().setImageTransferMode(FileParsingProperties.ImageTransferMode.INLINE);
        properties.getAi().setMaximumInlineImageBytes(0);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        properties.getAi().setMaximumInlineImageBytes(16 * 1024 * 1024 + 1);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        properties.getAi().setMaximumInlineImageBytes(8 * 1024 * 1024);
        properties.getAi().setMaximumInlineTotalBytes(4 * 1024 * 1024);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        properties.getAi().setMaximumInlineTotalBytes(32 * 1024 * 1024 + 1);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);
        properties.getAi().setMaximumInlineTotalBytes(16 * 1024 * 1024);
        assertThatCode(properties::validate).doesNotThrowAnyException();
        properties.getAi().setImageTransferMode(null);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalArgumentException.class);

        properties = validEnabledProperties();
        properties.getAi().setRequestTimeout(Duration.ZERO);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ai.requestTimeout");

        properties = validEnabledProperties();
        properties.getAi().setRequestTimeout(FileParsingProperties.REQUEST_TIMEOUT_CEILING.plusMillis(1));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ai.requestTimeout");
    }

    @Test
    void rejectsNonPositiveProcessingLimitsWhenEnabled() {
        FileParsingProperties properties = validEnabledProperties();
        properties.setMaxInputBytes(0);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxInputBytes");
    }

    @Test
    void rejectsInvalidExecutionConcurrencyConfiguration() {
        FileParsingProperties properties = validEnabledProperties();
        properties.getExecution().setMaxConcurrentJobs(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("execution.maxConcurrentJobs");

        properties = validEnabledProperties();
        properties.getExecution().setMaxConcurrentJobs(4);
        properties.getExecution().setMaxConcurrentJobsPerTenant(5);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("per-tenant job limit");

        properties = validEnabledProperties();
        properties.getExecution().setMaxConcurrentAiCalls(2);
        properties.getExecution().setMaxConcurrentAiCallsPerTenant(3);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("per-tenant AI limit");

        properties = validEnabledProperties();
        properties.getExecution().setThreadNamePrefix(" ");
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("threadNamePrefix");
    }

    @Test
    void rejectsInvalidRemoteDispatchConfigurationWhenEnabled() {
        FileParsingProperties nullTriggerModeProperties = validEnabledProperties();
        assertThatThrownBy(() -> nullTriggerModeProperties.getRemoteDispatch().setTriggerMode(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("triggerMode");

        FileParsingProperties properties = validEnabledProperties();
        properties.getRemoteDispatch().setMaxAttempts(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remoteDispatch.maxAttempts");

        properties = validEnabledProperties();
        properties.getRemoteDispatch().setTimeout(Duration.ZERO);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remoteDispatch.timeout");

        properties = validEnabledProperties();
        properties.getRemoteDispatch().setTimeout(FileParsingProperties.REMOTE_DISPATCH_TIMEOUT_CEILING.plusMillis(1));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remoteDispatch.timeout");
    }

    @Test
    void rejectsInvalidPreprocessConfigurationWhenEnabled() {
        FileParsingProperties properties = validEnabledProperties();
        properties.getPreprocess().setMaxArchiveMemberBytes(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxArchiveMemberBytes");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxArchiveTotalBytes(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxArchiveTotalBytes");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxArchiveDepth(-1);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxArchiveDepth");

        properties = validEnabledProperties();
        properties.getPreprocess().setAllowedArchiveMemberContentTypes(List.of("image/png", " "));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.allowedArchiveMemberContentTypes");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxImageWidth(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxImageWidth");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxImageHeight(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxImageHeight");

        properties = validEnabledProperties();
        properties.getPreprocess().setMaxImageSourcePixels(0);
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preprocess.maxImageSourcePixels");
    }

    @Test
    void acceptsEnabledPlaintextStorageWithoutEncryptionSecrets() {
        FileParsingProperties properties = validEnabledProperties();

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void acceptsSecondaryAppDocumentInputLimits() {
        FileParsingProperties properties = validEnabledProperties();
        properties.setMaxInputBytes(50L * 1024L * 1024L);
        properties.setMaxPages(200);
        properties.setMaxPixelsPerPage(25_000_000L);

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void acceptsEnabledConfigurationAtHardCeilings() {
        FileParsingProperties properties = validEnabledProperties();

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    private static FileParsingProperties validEnabledProperties() {
        FileParsingProperties properties = new FileParsingProperties();

        return properties;
    }
}
