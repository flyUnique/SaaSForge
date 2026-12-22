package io.saasforge.reporting.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.reporting")
public class ReportingProperties {

    private Limits limits = new Limits();
    private Runtime runtime = new Runtime();
    private Cache cache = new Cache();
    private Dispatch dispatch = new Dispatch();

    public void validate() {
        validateLimit(limits.maximumDatasets, 8, "limits.maximumDatasets");
        validateLimit(limits.maximumSheets, 20, "limits.maximumSheets");
        validateLimit(limits.maximumDagNodes, 10_000, "limits.maximumDagNodes");
        validateLimit(limits.previewRowsPerDataset, 5_000, "limits.previewRowsPerDataset");
        validateLimit(limits.maximumRepeatRows, 100_000, "limits.maximumRepeatRows");
        validateLimit(limits.inlineSnapshotBytes, 5L * 1024 * 1024, "limits.inlineSnapshotBytes");
        validateLimit(limits.definitionBytes, 1024 * 1024, "limits.definitionBytes");
        validateLimit(limits.compiledPlanBytes, 5 * 1024 * 1024, "limits.compiledPlanBytes");
        validateLimit(limits.parameterBytes, 64 * 1024, "limits.parameterBytes");
        validateLimit(limits.validationBytes, 64 * 1024, "limits.validationBytes");
        validateLimit(limits.manifestBytes, 1024 * 1024, "limits.manifestBytes");
        validateLimit(limits.maximumValidationIssues, 200, "limits.maximumValidationIssues");
        requirePositiveDuration(limits.previewTimeout, "limits.previewTimeout");
        validateLimit(runtime.datasetConcurrency, 4, "runtime.datasetConcurrency");
        requirePositive(runtime.maximumAttempts, "runtime.maximumAttempts");
        requirePositiveDuration(runtime.executionTimeout, "runtime.executionTimeout");
        validateLimit(runtime.maximumConcurrentExecutionsPerTenant, 32,
                "runtime.maximumConcurrentExecutionsPerTenant");
        validateLimit(runtime.maximumConcurrentExportsPerTenant, 16,
                "runtime.maximumConcurrentExportsPerTenant");
        validateLimit(runtime.maximumConcurrentPreviewsPerTenant, 32,
                "runtime.maximumConcurrentPreviewsPerTenant");
        validateLimit(runtime.maximumSubmissionsPerTenantPerDay, 10_000,
                "runtime.maximumSubmissionsPerTenantPerDay");
        validateLimit(runtime.maximumExportsPerTenantPerDay, 10_000,
                "runtime.maximumExportsPerTenantPerDay");
        validateLimit(runtime.maximumFileBackedPayloadsPerSnapshot, 1_024,
                "runtime.maximumFileBackedPayloadsPerSnapshot");
        requirePositive(cache.maximumPlans, "cache.maximumPlans");
        requirePositiveDuration(cache.expireAfterAccess, "cache.expireAfterAccess");
        requirePositiveDuration(cache.distributedTtl, "cache.distributedTtl");
        if (dispatch.mode == null) {
            throw new IllegalArgumentException("dispatch.mode is required");
        }
    }

    public Limits getLimits() {
        return limits;
    }

    public void setLimits(Limits limits) {
        this.limits = limits == null ? new Limits() : limits;
    }

    public Runtime getRuntime() {
        return runtime;
    }

    public void setRuntime(Runtime runtime) {
        this.runtime = runtime == null ? new Runtime() : runtime;
    }

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache == null ? new Cache() : cache;
    }

    public Dispatch getDispatch() {
        return dispatch;
    }

    public void setDispatch(Dispatch dispatch) {
        this.dispatch = dispatch == null ? new Dispatch() : dispatch;
    }

    private static void validateLimit(long value, long maximum, String name) {
        requirePositive(value, name);
        if (value > maximum) {
            throw new IllegalArgumentException(name + " must not exceed " + maximum);
        }
    }

    private static void requirePositive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requirePositiveDuration(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    public static final class Limits {

        private int maximumDatasets = 8;
        private int maximumSheets = 20;
        private int maximumDagNodes = 10_000;
        private int previewRowsPerDataset = 5_000;
        private int maximumRepeatRows = 100_000;
        private long inlineSnapshotBytes = 5L * 1024 * 1024;
        private int definitionBytes = 1024 * 1024;
        private int compiledPlanBytes = 5 * 1024 * 1024;
        private int parameterBytes = 64 * 1024;
        private int validationBytes = 64 * 1024;
        private int manifestBytes = 1024 * 1024;
        private int maximumValidationIssues = 200;
        private Duration previewTimeout = Duration.ofSeconds(10);

        public int getMaximumDatasets() { return maximumDatasets; }
        public void setMaximumDatasets(int maximumDatasets) { this.maximumDatasets = maximumDatasets; }
        public int getMaximumSheets() { return maximumSheets; }
        public void setMaximumSheets(int maximumSheets) { this.maximumSheets = maximumSheets; }
        public int getMaximumDagNodes() { return maximumDagNodes; }
        public void setMaximumDagNodes(int maximumDagNodes) { this.maximumDagNodes = maximumDagNodes; }
        public int getPreviewRowsPerDataset() { return previewRowsPerDataset; }
        public void setPreviewRowsPerDataset(int previewRowsPerDataset) { this.previewRowsPerDataset = previewRowsPerDataset; }
        public int getMaximumRepeatRows() { return maximumRepeatRows; }
        public void setMaximumRepeatRows(int maximumRepeatRows) { this.maximumRepeatRows = maximumRepeatRows; }
        public long getInlineSnapshotBytes() { return inlineSnapshotBytes; }
        public void setInlineSnapshotBytes(long inlineSnapshotBytes) { this.inlineSnapshotBytes = inlineSnapshotBytes; }
        public int getDefinitionBytes() { return definitionBytes; }
        public void setDefinitionBytes(int definitionBytes) { this.definitionBytes = definitionBytes; }
        public int getCompiledPlanBytes() { return compiledPlanBytes; }
        public void setCompiledPlanBytes(int compiledPlanBytes) { this.compiledPlanBytes = compiledPlanBytes; }
        public int getParameterBytes() { return parameterBytes; }
        public void setParameterBytes(int parameterBytes) { this.parameterBytes = parameterBytes; }
        public int getValidationBytes() { return validationBytes; }
        public void setValidationBytes(int validationBytes) { this.validationBytes = validationBytes; }
        public int getManifestBytes() { return manifestBytes; }
        public void setManifestBytes(int manifestBytes) { this.manifestBytes = manifestBytes; }
        public int getMaximumValidationIssues() { return maximumValidationIssues; }
        public void setMaximumValidationIssues(int maximumValidationIssues) { this.maximumValidationIssues = maximumValidationIssues; }
        public Duration getPreviewTimeout() { return previewTimeout; }
        public void setPreviewTimeout(Duration previewTimeout) { this.previewTimeout = previewTimeout; }
    }

    public static final class Runtime {

        private int datasetConcurrency = 4;
        private int maximumAttempts = 3;
        private Duration executionTimeout = Duration.ofMinutes(15);
        private int maximumConcurrentExecutionsPerTenant = 4;
        private int maximumConcurrentExportsPerTenant = 2;
        private int maximumConcurrentPreviewsPerTenant = 4;
        private int maximumSubmissionsPerTenantPerDay = 200;
        private int maximumExportsPerTenantPerDay = 100;
        private int maximumFileBackedPayloadsPerSnapshot = 64;

        public int getDatasetConcurrency() { return datasetConcurrency; }
        public void setDatasetConcurrency(int datasetConcurrency) { this.datasetConcurrency = datasetConcurrency; }
        public int getMaximumAttempts() { return maximumAttempts; }
        public void setMaximumAttempts(int maximumAttempts) { this.maximumAttempts = maximumAttempts; }
        public Duration getExecutionTimeout() { return executionTimeout; }
        public void setExecutionTimeout(Duration executionTimeout) { this.executionTimeout = executionTimeout; }
        public int getMaximumConcurrentExecutionsPerTenant() { return maximumConcurrentExecutionsPerTenant; }
        public void setMaximumConcurrentExecutionsPerTenant(int maximumConcurrentExecutionsPerTenant) {
            this.maximumConcurrentExecutionsPerTenant = maximumConcurrentExecutionsPerTenant;
        }
        public int getMaximumConcurrentExportsPerTenant() { return maximumConcurrentExportsPerTenant; }
        public void setMaximumConcurrentExportsPerTenant(int maximumConcurrentExportsPerTenant) {
            this.maximumConcurrentExportsPerTenant = maximumConcurrentExportsPerTenant;
        }
        public int getMaximumConcurrentPreviewsPerTenant() { return maximumConcurrentPreviewsPerTenant; }
        public void setMaximumConcurrentPreviewsPerTenant(int maximumConcurrentPreviewsPerTenant) {
            this.maximumConcurrentPreviewsPerTenant = maximumConcurrentPreviewsPerTenant;
        }
        public int getMaximumSubmissionsPerTenantPerDay() { return maximumSubmissionsPerTenantPerDay; }
        public void setMaximumSubmissionsPerTenantPerDay(int maximumSubmissionsPerTenantPerDay) {
            this.maximumSubmissionsPerTenantPerDay = maximumSubmissionsPerTenantPerDay;
        }
        public int getMaximumExportsPerTenantPerDay() { return maximumExportsPerTenantPerDay; }
        public void setMaximumExportsPerTenantPerDay(int maximumExportsPerTenantPerDay) {
            this.maximumExportsPerTenantPerDay = maximumExportsPerTenantPerDay;
        }
        public int getMaximumFileBackedPayloadsPerSnapshot() { return maximumFileBackedPayloadsPerSnapshot; }
        public void setMaximumFileBackedPayloadsPerSnapshot(int maximumFileBackedPayloadsPerSnapshot) {
            this.maximumFileBackedPayloadsPerSnapshot = maximumFileBackedPayloadsPerSnapshot;
        }
    }

    public static final class Cache {

        private long maximumPlans = 1_000;
        private Duration expireAfterAccess = Duration.ofHours(1);
        private boolean distributedEnabled = false;
        private Duration distributedTtl = Duration.ofHours(1);

        public long getMaximumPlans() { return maximumPlans; }
        public void setMaximumPlans(long maximumPlans) { this.maximumPlans = maximumPlans; }
        public Duration getExpireAfterAccess() { return expireAfterAccess; }
        public void setExpireAfterAccess(Duration expireAfterAccess) { this.expireAfterAccess = expireAfterAccess; }
        public boolean isDistributedEnabled() { return distributedEnabled; }
        public void setDistributedEnabled(boolean distributedEnabled) { this.distributedEnabled = distributedEnabled; }
        public Duration getDistributedTtl() { return distributedTtl; }
        public void setDistributedTtl(Duration distributedTtl) { this.distributedTtl = distributedTtl; }
    }

    public static final class Dispatch {

        private Mode mode = Mode.ASYNC_TASK;

        public Mode getMode() { return mode; }
        public void setMode(Mode mode) { this.mode = mode; }
    }

    public enum Mode {
        ASYNC_TASK
    }
}
