package io.saasforge.fileparsing.config;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.file-parsing")
public class FileParsingProperties {

    public enum ImageTransferMode {
        URL,
        INLINE
    }

    public static final long MAX_INPUT_BYTES_CEILING = 50L * 1024 * 1024;
    public static final int MAX_PAGES_CEILING = 200;
    public static final long DEFAULT_MAX_INPUT_BYTES = MAX_INPUT_BYTES_CEILING;
    public static final int DEFAULT_MAX_PAGES = MAX_PAGES_CEILING;
    public static final long DEFAULT_MAX_ARCHIVE_BYTES = 20L * 1024 * 1024;
    public static final long MAX_PIXELS_PER_PAGE_CEILING = 40_000_000L;
    public static final Duration REQUEST_TIMEOUT_CEILING = Duration.ofMinutes(15);
    public static final int STAGE_MAX_ATTEMPTS_CEILING = 3;
    public static final int MAX_PAGE_SIZE_CEILING = 100;
    public static final int MAX_SAFE_RECEIPT_PAYLOAD_BYTES_CEILING = 16 * 1024;
    public static final Duration INTERMEDIATE_RETENTION_CEILING = Duration.ofDays(7);
    public static final int AI_MAXIMUM_TEXT_CHARS_CEILING = 32_000;
    public static final int REMOTE_DISPATCH_MAX_ATTEMPTS_CEILING = 10;
    public static final Duration REMOTE_DISPATCH_TIMEOUT_CEILING = Duration.ofMinutes(10);
    public static final int PREPROCESS_MAX_ARCHIVE_MEMBERS_CEILING = 100;
    public static final int PREPROCESS_MAX_ARCHIVE_DEPTH_CEILING = 3;
    public static final int PREPROCESS_LOCAL_PDF_RENDER_DPI_CEILING = 144;
    public static final Duration PREPROCESS_LOCAL_PDF_RENDER_TIMEOUT_CEILING = Duration.ofSeconds(60);
    public static final int PREPROCESS_MAX_IMAGE_DIMENSION_CEILING = 8_000;
    public static final long PREPROCESS_MAX_IMAGE_SOURCE_PIXELS_CEILING = 40_000_000L;

    private long maxInputBytes = DEFAULT_MAX_INPUT_BYTES;
    private int maxPages = DEFAULT_MAX_PAGES;
    private long maxPixelsPerPage = MAX_PIXELS_PER_PAGE_CEILING;
    private Duration requestTimeout = REQUEST_TIMEOUT_CEILING;
    private AsyncJobTriggerMode requestTriggerMode = AsyncJobTriggerMode.THREAD;
    private int stageMaxAttempts = STAGE_MAX_ATTEMPTS_CEILING;
    private int maxPageSize = MAX_PAGE_SIZE_CEILING;
    private int maxSafeReceiptPayloadBytes = MAX_SAFE_RECEIPT_PAYLOAD_BYTES_CEILING;
    private Duration intermediateRetention = INTERMEDIATE_RETENTION_CEILING;
    private Ai ai = new Ai();
    private Execution execution = new Execution();
    private RemoteDispatch remoteDispatch = new RemoteDispatch();
    private Preprocess preprocess = new Preprocess();
    private long resourcePolicyGeneration = 1;
    public long getResourcePolicyGeneration() { return resourcePolicyGeneration; }
    public void setResourcePolicyGeneration(long value) { resourcePolicyGeneration = value; }
    private int resourceConcurrency = 4;
    private int ownerConcurrency = 4;
    public int getOwnerConcurrency() { return ownerConcurrency; }
    public void setOwnerConcurrency(int value) { ownerConcurrency=value; }
    private int resourceTenantConcurrency = 2;
    private int resourceAdmissionsPerMinute = 60;
    public int getResourceConcurrency() { return resourceConcurrency; }
    public void setResourceConcurrency(int value) { resourceConcurrency = value; }
    public int getResourceTenantConcurrency() { return resourceTenantConcurrency; }
    public void setResourceTenantConcurrency(int value) { resourceTenantConcurrency = value; }
    public int getResourceAdmissionsPerMinute() { return resourceAdmissionsPerMinute; }
    public void setResourceAdmissionsPerMinute(int value) { resourceAdmissionsPerMinute = value; }
    private long lightMaximumInputBytes = 256 * 1024;
    private int lightExecutionCapacity = 2;
    private int heavyExecutionCapacity = 2;

    public long getLightMaximumInputBytes() { return lightMaximumInputBytes; }
    public void setLightMaximumInputBytes(long value) {
        if (value < 1 || value > 2 * 1024 * 1024) throw new IllegalArgumentException("light input threshold must be 1..2097152");
        lightMaximumInputBytes = value;
    }
    public int getLightExecutionCapacity() { return lightExecutionCapacity; }
    public void setLightExecutionCapacity(int value) { lightExecutionCapacity = value; }
    public int getHeavyExecutionCapacity() { return heavyExecutionCapacity; }
    public void setHeavyExecutionCapacity(int value) { heavyExecutionCapacity = value; }

    public void validate() {
        if (resourcePolicyGeneration < 1) throw new IllegalArgumentException("resourcePolicyGeneration must be positive");
        requirePositiveAtMost(resourceConcurrency, 1000, "resourceConcurrency");
        requirePositiveAtMost(ownerConcurrency,32,"ownerConcurrency");
        requirePositiveAtMost(resourceTenantConcurrency, resourceConcurrency, "resourceTenantConcurrency");
        requirePositiveAtMost(resourceAdmissionsPerMinute, 100000, "resourceAdmissionsPerMinute");
        requirePositiveAtMost(lightExecutionCapacity, 32, "lightExecutionCapacity");
        requirePositiveAtMost(heavyExecutionCapacity, 32, "heavyExecutionCapacity");
        requirePositiveAtMost(maxInputBytes, MAX_INPUT_BYTES_CEILING, "maxInputBytes");
        requirePositiveAtMost(maxPages, MAX_PAGES_CEILING, "maxPages");
        requirePositiveAtMost(maxPixelsPerPage, MAX_PIXELS_PER_PAGE_CEILING, "maxPixelsPerPage");
        requirePositiveAtMost(requestTimeout, REQUEST_TIMEOUT_CEILING, "requestTimeout");
        if (requestTriggerMode == null) {
            throw new IllegalArgumentException("file-parsing requestTriggerMode must not be null");
        }
        requirePositiveAtMost(stageMaxAttempts, STAGE_MAX_ATTEMPTS_CEILING, "stageMaxAttempts");
        requirePositiveAtMost(maxPageSize, MAX_PAGE_SIZE_CEILING, "maxPageSize");
        requirePositiveAtMost(
                maxSafeReceiptPayloadBytes,
                MAX_SAFE_RECEIPT_PAYLOAD_BYTES_CEILING,
                "maxSafeReceiptPayloadBytes"
        );
        requirePositiveAtMost(intermediateRetention, INTERMEDIATE_RETENTION_CEILING, "intermediateRetention");
        ai.validate();
        execution.validate();
        remoteDispatch.validate();
        preprocess.validate();
    }

    private static void requirePositiveAtMost(long value, long ceiling, String field) {
        if (value < 1 || value > ceiling) {
            throw new IllegalArgumentException("file-parsing " + field + " must be between 1 and " + ceiling);
        }
    }

    private static void requireNonNegativeAtMost(int value, int ceiling, String field) {
        if (value < 0 || value > ceiling) {
            throw new IllegalArgumentException("file-parsing " + field + " must be between 0 and " + ceiling);
        }
    }

    private static void requirePositiveAtMost(Duration value, Duration ceiling, String field) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(ceiling) > 0) {
            throw new IllegalArgumentException("file-parsing " + field + " must be positive and at most " + ceiling);
        }
    }

    public long getMaxInputBytes() {
        return maxInputBytes;
    }

    public void setMaxInputBytes(long maxInputBytes) {
        this.maxInputBytes = maxInputBytes;
    }

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        this.maxPages = maxPages;
    }

    public long getMaxPixelsPerPage() {
        return maxPixelsPerPage;
    }

    public void setMaxPixelsPerPage(long maxPixelsPerPage) {
        this.maxPixelsPerPage = maxPixelsPerPage;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public AsyncJobTriggerMode getRequestTriggerMode() {
        return requestTriggerMode;
    }

    public void setRequestTriggerMode(AsyncJobTriggerMode requestTriggerMode) {
        if (requestTriggerMode == null) {
            throw new IllegalArgumentException("requestTriggerMode must not be null");
        }
        this.requestTriggerMode = requestTriggerMode;
    }

    public int getStageMaxAttempts() {
        return stageMaxAttempts;
    }

    public void setStageMaxAttempts(int stageMaxAttempts) {
        this.stageMaxAttempts = stageMaxAttempts;
    }

    public int getMaxPageSize() {
        return maxPageSize;
    }

    public void setMaxPageSize(int maxPageSize) {
        this.maxPageSize = maxPageSize;
    }

    public int getMaxSafeReceiptPayloadBytes() {
        return maxSafeReceiptPayloadBytes;
    }

    public void setMaxSafeReceiptPayloadBytes(int maxSafeReceiptPayloadBytes) {
        this.maxSafeReceiptPayloadBytes = maxSafeReceiptPayloadBytes;
    }

    public Duration getIntermediateRetention() {
        return intermediateRetention;
    }

    public void setIntermediateRetention(Duration intermediateRetention) {
        this.intermediateRetention = intermediateRetention;
    }

    public Ai getAi() {
        return ai;
    }

    public void setAi(Ai ai) {
        this.ai = ai == null ? new Ai() : ai;
    }

    public Execution getExecution() {
        return execution;
    }

    public void setExecution(Execution execution) {
        this.execution = execution == null ? new Execution() : execution;
    }

    public RemoteDispatch getRemoteDispatch() {
        return remoteDispatch;
    }

    public void setRemoteDispatch(RemoteDispatch remoteDispatch) {
        this.remoteDispatch = remoteDispatch == null ? new RemoteDispatch() : remoteDispatch;
    }

    public Preprocess getPreprocess() {
        return preprocess;
    }

    public void setPreprocess(Preprocess preprocess) {
        this.preprocess = preprocess == null ? new Preprocess() : preprocess;
    }

    public static class Preprocess {

        private boolean localPdfRenderingEnabled;
        private int localPdfRenderDpi = 96;
        private Duration localPdfRenderTimeout = Duration.ofSeconds(30);
        private int maxArchiveMembers = 50;
        private long maxArchiveMemberBytes = DEFAULT_MAX_ARCHIVE_BYTES;
        private long maxArchiveTotalBytes = DEFAULT_MAX_ARCHIVE_BYTES;
        private int maxArchiveDepth = 0;
        private int maxImageWidth = PREPROCESS_MAX_IMAGE_DIMENSION_CEILING;
        private int maxImageHeight = PREPROCESS_MAX_IMAGE_DIMENSION_CEILING;
        private long maxImagePixels = MAX_PIXELS_PER_PAGE_CEILING;
        private long maxImageSourcePixels = PREPROCESS_MAX_IMAGE_SOURCE_PIXELS_CEILING;
        private List<String> allowedArchiveMemberContentTypes = List.of(
                "application/pdf",
                "image/jpeg",
                "image/png",
                "image/webp",
                "text/plain",
                "application/json",
                "text/csv"
        );

        private void validate() {
            requirePositiveAtMost(
                    maxArchiveMembers,
                    PREPROCESS_MAX_ARCHIVE_MEMBERS_CEILING,
                    "preprocess.maxArchiveMembers"
            );
            requirePositiveAtMost(
                    maxArchiveMemberBytes,
                    MAX_INPUT_BYTES_CEILING,
                    "preprocess.maxArchiveMemberBytes"
            );
            requirePositiveAtMost(
                    maxArchiveTotalBytes,
                    MAX_INPUT_BYTES_CEILING,
                    "preprocess.maxArchiveTotalBytes"
            );
            requireNonNegativeAtMost(
                    maxArchiveDepth,
                    PREPROCESS_MAX_ARCHIVE_DEPTH_CEILING,
                    "preprocess.maxArchiveDepth"
            );
            requirePositiveAtMost(
                    localPdfRenderDpi,
                    PREPROCESS_LOCAL_PDF_RENDER_DPI_CEILING,
                    "preprocess.localPdfRenderDpi"
            );
            requirePositiveAtMost(
                    localPdfRenderTimeout,
                    PREPROCESS_LOCAL_PDF_RENDER_TIMEOUT_CEILING,
                    "preprocess.localPdfRenderTimeout"
            );
            requirePositiveAtMost(
                    maxImageWidth,
                    PREPROCESS_MAX_IMAGE_DIMENSION_CEILING,
                    "preprocess.maxImageWidth"
            );
            requirePositiveAtMost(
                    maxImageHeight,
                    PREPROCESS_MAX_IMAGE_DIMENSION_CEILING,
                    "preprocess.maxImageHeight"
            );
            requirePositiveAtMost(maxImagePixels, MAX_PIXELS_PER_PAGE_CEILING, "preprocess.maxImagePixels");
            requirePositiveAtMost(
                    maxImageSourcePixels,
                    PREPROCESS_MAX_IMAGE_SOURCE_PIXELS_CEILING,
                    "preprocess.maxImageSourcePixels"
            );
            if (allowedArchiveMemberContentTypes == null
                    || allowedArchiveMemberContentTypes.isEmpty()
                    || allowedArchiveMemberContentTypes.stream().anyMatch(value -> value == null || value.isBlank())) {
                throw new IllegalArgumentException(
                        "file-parsing preprocess.allowedArchiveMemberContentTypes must not be empty or blank"
                );
            }
        }

        public boolean isLocalPdfRenderingEnabled() {
            return localPdfRenderingEnabled;
        }

        public void setLocalPdfRenderingEnabled(boolean localPdfRenderingEnabled) {
            this.localPdfRenderingEnabled = localPdfRenderingEnabled;
        }

        public int getLocalPdfRenderDpi() {
            return localPdfRenderDpi;
        }

        public void setLocalPdfRenderDpi(int localPdfRenderDpi) {
            this.localPdfRenderDpi = localPdfRenderDpi;
        }

        public Duration getLocalPdfRenderTimeout() {
            return localPdfRenderTimeout;
        }

        public void setLocalPdfRenderTimeout(Duration localPdfRenderTimeout) {
            this.localPdfRenderTimeout = localPdfRenderTimeout;
        }

        public int getMaxArchiveMembers() {
            return maxArchiveMembers;
        }

        public void setMaxArchiveMembers(int maxArchiveMembers) {
            this.maxArchiveMembers = maxArchiveMembers;
        }

        public long getMaxArchiveMemberBytes() {
            return maxArchiveMemberBytes;
        }

        public void setMaxArchiveMemberBytes(long maxArchiveMemberBytes) {
            this.maxArchiveMemberBytes = maxArchiveMemberBytes;
        }

        public long getMaxArchiveTotalBytes() {
            return maxArchiveTotalBytes;
        }

        public void setMaxArchiveTotalBytes(long maxArchiveTotalBytes) {
            this.maxArchiveTotalBytes = maxArchiveTotalBytes;
        }

        public int getMaxArchiveDepth() {
            return maxArchiveDepth;
        }

        public void setMaxArchiveDepth(int maxArchiveDepth) {
            this.maxArchiveDepth = maxArchiveDepth;
        }

        public int getMaxImageWidth() {
            return maxImageWidth;
        }

        public void setMaxImageWidth(int maxImageWidth) {
            this.maxImageWidth = maxImageWidth;
        }

        public int getMaxImageHeight() {
            return maxImageHeight;
        }

        public void setMaxImageHeight(int maxImageHeight) {
            this.maxImageHeight = maxImageHeight;
        }

        public long getMaxImagePixels() {
            return maxImagePixels;
        }

        public void setMaxImagePixels(long maxImagePixels) {
            this.maxImagePixels = maxImagePixels;
        }

        public long getMaxImageSourcePixels() {
            return maxImageSourcePixels;
        }

        public void setMaxImageSourcePixels(long maxImageSourcePixels) {
            this.maxImageSourcePixels = maxImageSourcePixels;
        }

        public Set<String> getAllowedArchiveMemberContentTypes() {
            return Set.copyOf(allowedArchiveMemberContentTypes);
        }

        public void setAllowedArchiveMemberContentTypes(List<String> allowedArchiveMemberContentTypes) {
            this.allowedArchiveMemberContentTypes = allowedArchiveMemberContentTypes == null
                    ? List.of()
                    : List.copyOf(allowedArchiveMemberContentTypes);
        }

        public void setAllowedArchiveMemberContentTypes(Set<String> allowedArchiveMemberContentTypes) {
            this.allowedArchiveMemberContentTypes = allowedArchiveMemberContentTypes == null
                    ? List.of()
                    : List.copyOf(allowedArchiveMemberContentTypes);
        }
    }

    public static class Ai {

        private String structuredTextUseCaseCode = "file-parse.structured-text-v1";
        private int maximumTextChars = AI_MAXIMUM_TEXT_CHARS_CEILING;
        private Duration requestTimeout = Duration.ofMinutes(3);
        private ImageTransferMode imageTransferMode = ImageTransferMode.URL;
        private int maximumInlineImageBytes = 8 * 1024 * 1024;
        private int maximumInlineTotalBytes = 16 * 1024 * 1024;

        public void validate() {
            if (structuredTextUseCaseCode == null || structuredTextUseCaseCode.isBlank()) {
                throw new IllegalArgumentException("file-parsing AI structuredTextUseCaseCode must not be blank");
            }
            requirePositiveAtMost(maximumTextChars, AI_MAXIMUM_TEXT_CHARS_CEILING, "ai.maximumTextChars");
            requirePositiveAtMost(requestTimeout, REQUEST_TIMEOUT_CEILING, "ai.requestTimeout");
            if (imageTransferMode == null) {
                throw new IllegalArgumentException("file-parsing AI imageTransferMode must not be null");
            }
            requirePositiveAtMost(maximumInlineImageBytes, 16 * 1024 * 1024, "ai.maximumInlineImageBytes");
            requirePositiveAtMost(maximumInlineTotalBytes, 32 * 1024 * 1024, "ai.maximumInlineTotalBytes");
            if (maximumInlineTotalBytes < maximumInlineImageBytes) {
                throw new IllegalArgumentException("file-parsing AI total image limit must cover the per-image limit");
            }
        }

        public ImageTransferMode getImageTransferMode() {
            return imageTransferMode;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public void setImageTransferMode(ImageTransferMode imageTransferMode) {
            this.imageTransferMode = imageTransferMode;
        }

        public int getMaximumInlineImageBytes() {
            return maximumInlineImageBytes;
        }

        public void setMaximumInlineImageBytes(int maximumInlineImageBytes) {
            this.maximumInlineImageBytes = maximumInlineImageBytes;
        }

        public int getMaximumInlineTotalBytes() {
            return maximumInlineTotalBytes;
        }

        public void setMaximumInlineTotalBytes(int maximumInlineTotalBytes) {
            this.maximumInlineTotalBytes = maximumInlineTotalBytes;
        }


        public String getStructuredTextUseCaseCode() {
            return structuredTextUseCaseCode;
        }

        public void setStructuredTextUseCaseCode(String structuredTextUseCaseCode) {
            this.structuredTextUseCaseCode = structuredTextUseCaseCode;
        }

        public int getMaximumTextChars() {
            return maximumTextChars;
        }

        public void setMaximumTextChars(int maximumTextChars) {
            this.maximumTextChars = maximumTextChars;
        }
    }

    public static class Execution {

        private boolean virtualThreadsEnabled = true;
        private int maxConcurrentJobs = 16;
        private int unitParallelism = 4;
        public int getUnitParallelism() { return unitParallelism; }
        public void setUnitParallelism(int value) {
            if (value < 1 || value > 32) throw new IllegalArgumentException("unit parallelism must be 1 to 32");
            unitParallelism = value;
        }
        private int maxConcurrentJobsPerTenant = 8;
        private int maxConcurrentAiCalls = 12;
        private int maxConcurrentAiCallsPerTenant = 4;
        private int maxConcurrentPdfRenders = 4;
        private String threadNamePrefix = "file-parse-virtual-";

        public void validate() {
            requirePositive(maxConcurrentJobs, "execution.maxConcurrentJobs");
            requirePositive(maxConcurrentJobsPerTenant, "execution.maxConcurrentJobsPerTenant");
            requirePositive(maxConcurrentAiCalls, "execution.maxConcurrentAiCalls");
            requirePositive(maxConcurrentAiCallsPerTenant, "execution.maxConcurrentAiCallsPerTenant");
            requirePositive(maxConcurrentPdfRenders, "execution.maxConcurrentPdfRenders");
            if (maxConcurrentJobsPerTenant > maxConcurrentJobs) {
                throw new IllegalArgumentException(
                        "file-parsing execution per-tenant job limit must not exceed the global limit"
                );
            }
            if (maxConcurrentAiCallsPerTenant > maxConcurrentAiCalls) {
                throw new IllegalArgumentException(
                        "file-parsing execution per-tenant AI limit must not exceed the global limit"
                );
            }
            if (threadNamePrefix == null || threadNamePrefix.isBlank()) {
                throw new IllegalArgumentException("file-parsing execution.threadNamePrefix must not be blank");
            }
        }

        private static void requirePositive(int value, String field) {
            if (value < 1) {
                throw new IllegalArgumentException("file-parsing " + field + " must be positive");
            }
        }

        public boolean isVirtualThreadsEnabled() {
            return virtualThreadsEnabled;
        }

        public void setVirtualThreadsEnabled(boolean virtualThreadsEnabled) {
            this.virtualThreadsEnabled = virtualThreadsEnabled;
        }

        public int getMaxConcurrentJobs() {
            return maxConcurrentJobs;
        }

        public void setMaxConcurrentJobs(int maxConcurrentJobs) {
            this.maxConcurrentJobs = maxConcurrentJobs;
        }

        public int getMaxConcurrentJobsPerTenant() {
            return maxConcurrentJobsPerTenant;
        }

        public void setMaxConcurrentJobsPerTenant(int maxConcurrentJobsPerTenant) {
            this.maxConcurrentJobsPerTenant = maxConcurrentJobsPerTenant;
        }

        public int getMaxConcurrentAiCalls() {
            return maxConcurrentAiCalls;
        }

        public void setMaxConcurrentAiCalls(int maxConcurrentAiCalls) {
            this.maxConcurrentAiCalls = maxConcurrentAiCalls;
        }

        public int getMaxConcurrentAiCallsPerTenant() {
            return maxConcurrentAiCallsPerTenant;
        }

        public void setMaxConcurrentAiCallsPerTenant(int maxConcurrentAiCallsPerTenant) {
            this.maxConcurrentAiCallsPerTenant = maxConcurrentAiCallsPerTenant;
        }

        public int getMaxConcurrentPdfRenders() {
            return maxConcurrentPdfRenders;
        }

        public void setMaxConcurrentPdfRenders(int maxConcurrentPdfRenders) {
            this.maxConcurrentPdfRenders = maxConcurrentPdfRenders;
        }

        public String getThreadNamePrefix() {
            return threadNamePrefix;
        }

        public void setThreadNamePrefix(String threadNamePrefix) {
            this.threadNamePrefix = threadNamePrefix;
        }
    }

    public static class RemoteDispatch {

        private boolean enabled = true;
        private AsyncJobTriggerMode triggerMode = AsyncJobTriggerMode.THREAD;
        private int maxAttempts = 3;
        private Duration timeout = Duration.ofMinutes(5);

        private void validate() {
            if (!enabled) {
                return;
            }
            if (triggerMode == null) {
                throw new IllegalArgumentException("file-parsing remoteDispatch.triggerMode must not be null");
            }
            requirePositiveAtMost(maxAttempts, REMOTE_DISPATCH_MAX_ATTEMPTS_CEILING, "remoteDispatch.maxAttempts");
            requirePositiveAtMost(timeout, REMOTE_DISPATCH_TIMEOUT_CEILING, "remoteDispatch.timeout");
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public AsyncJobTriggerMode getTriggerMode() {
            return triggerMode;
        }

        public void setTriggerMode(AsyncJobTriggerMode triggerMode) {
            if (triggerMode == null) {
                throw new IllegalArgumentException("triggerMode must not be null");
            }
            this.triggerMode = triggerMode;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }
    }
}
