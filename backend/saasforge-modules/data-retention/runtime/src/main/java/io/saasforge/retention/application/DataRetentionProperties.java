package io.saasforge.retention.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.data-retention", ignoreUnknownFields = false)
public class DataRetentionProperties {

    public static final int MAX_BATCH_SIZE = 5_000;
    public static final int MAX_TENANT_PAGE_SIZE = 1_000;
    public static final long MAX_ROWS_HARD_LIMIT = 10_000_000L;
    public static final Duration MAX_RUNTIME_HARD_LIMIT = Duration.ofHours(12);

    private int batchSize = 500;
    private int tenantPageSize = 100;
    private long maxRowsPerRun = 100_000L;
    private Duration maxRuntime = Duration.ofMinutes(20);

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getTenantPageSize() {
        return tenantPageSize;
    }

    public void setTenantPageSize(int tenantPageSize) {
        this.tenantPageSize = tenantPageSize;
    }

    public long getMaxRowsPerRun() {
        return maxRowsPerRun;
    }

    public void setMaxRowsPerRun(long maxRowsPerRun) {
        this.maxRowsPerRun = maxRowsPerRun;
    }

    public Duration getMaxRuntime() {
        return maxRuntime;
    }

    public void setMaxRuntime(Duration maxRuntime) {
        this.maxRuntime = maxRuntime;
    }

    public void validate() {
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("batchSize must be between 1 and 5000");
        }
        if (tenantPageSize < 1 || tenantPageSize > MAX_TENANT_PAGE_SIZE) {
            throw new IllegalArgumentException("tenantPageSize must be between 1 and 1000");
        }
        if (maxRowsPerRun < 1 || maxRowsPerRun > MAX_ROWS_HARD_LIMIT) {
            throw new IllegalArgumentException("maxRowsPerRun must be between 1 and 10000000");
        }
        if (maxRuntime == null || maxRuntime.isZero() || maxRuntime.isNegative()
                || maxRuntime.compareTo(MAX_RUNTIME_HARD_LIMIT) > 0) {
            throw new IllegalArgumentException("maxRuntime must be between PT0S exclusive and PT12H inclusive");
        }
    }
}
