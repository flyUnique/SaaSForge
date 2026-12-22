package io.saasforge.bi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties(prefix = "saasforge.bi")
public final class BiProperties {

    private static final long MAXIMUM_CACHE_BYTES = 64L * 1024 * 1024;
    private static final long MAXIMUM_CACHE_ENTRY_BYTES = 4L * 1024 * 1024;
    private static final int MAXIMUM_CACHE_ENTRY_CELLS = 50_000;
    private static final int MAXIMUM_RESULT_ROWS = 10_000;
    private static final int MAXIMUM_RESULT_COLUMNS = 64;
    private static final int MAXIMUM_RESULT_STRING_LENGTH = 4_096;
    private static final long MAXIMUM_RESULT_BYTES = 16L * 1024 * 1024;
    private static final int MAXIMUM_DASHBOARD_WIDGETS = 50;
    private static final int MAXIMUM_DASHBOARD_FILTERS = 20;
    private static final int MAXIMUM_DASHBOARD_DATASETS = 20;
    private static final int MAXIMUM_REQUEST_CONCURRENCY = 4;
    private static final Duration MAXIMUM_CSV_VALIDITY = Duration.ofHours(1);

    private final Cache cache = new Cache();
    private final Result result = new Result();
    private final Dashboard dashboard = new Dashboard();
    private final Request request = new Request();
    private final Csv csv = new Csv();

    public Cache getCache() {
        return cache;
    }

    public Result getResult() {
        return result;
    }

    public Dashboard getDashboard() {
        return dashboard;
    }

    public Request getRequest() {
        return request;
    }

    public Csv getCsv() {
        return csv;
    }

    public void validate() {
        if (cache.ttlSeconds < 60 || cache.ttlSeconds > 300) {
            throw new IllegalArgumentException("cache.ttlSeconds must be between 60 and 300");
        }
        requirePositive(cache.maximumBytes, "cache.maximumBytes");
        requirePositive(cache.maximumEntryBytes, "cache.maximumEntryBytes");
        requirePositive(cache.maximumEntryCells, "cache.maximumEntryCells");
        requirePositive(result.maximumRows, "result.maximumRows");
        requirePositive(result.maximumColumns, "result.maximumColumns");
        requirePositive(result.maximumStringLength, "result.maximumStringLength");
        requirePositive(result.maximumBytes, "result.maximumBytes");
        requirePositive(dashboard.maximumWidgets, "dashboard.maximumWidgets");
        requirePositive(dashboard.maximumFilters, "dashboard.maximumFilters");
        requirePositive(dashboard.maximumUniqueDatasets, "dashboard.maximumUniqueDatasets");
        requirePositive(request.concurrency, "request.concurrency");
        if (csv.validity == null || csv.validity.isZero() || csv.validity.isNegative()) {
            throw new IllegalArgumentException("csv.validity must be positive");
        }
        requireAtMost(cache.maximumBytes, MAXIMUM_CACHE_BYTES, "cache.maximumBytes");
        requireAtMost(
                cache.maximumEntryBytes, MAXIMUM_CACHE_ENTRY_BYTES, "cache.maximumEntryBytes");
        requireAtMost(
                cache.maximumEntryCells, MAXIMUM_CACHE_ENTRY_CELLS, "cache.maximumEntryCells");
        requireAtMost(result.maximumRows, MAXIMUM_RESULT_ROWS, "result.maximumRows");
        requireAtMost(result.maximumColumns, MAXIMUM_RESULT_COLUMNS, "result.maximumColumns");
        requireAtMost(
                result.maximumStringLength,
                MAXIMUM_RESULT_STRING_LENGTH,
                "result.maximumStringLength"
        );
        requireAtMost(result.maximumBytes, MAXIMUM_RESULT_BYTES, "result.maximumBytes");
        requireAtMost(
                dashboard.maximumWidgets,
                MAXIMUM_DASHBOARD_WIDGETS,
                "dashboard.maximumWidgets"
        );
        requireAtMost(
                dashboard.maximumFilters,
                MAXIMUM_DASHBOARD_FILTERS,
                "dashboard.maximumFilters"
        );
        requireAtMost(
                dashboard.maximumUniqueDatasets,
                MAXIMUM_DASHBOARD_DATASETS,
                "dashboard.maximumUniqueDatasets"
        );
        requireAtMost(
                request.concurrency, MAXIMUM_REQUEST_CONCURRENCY, "request.concurrency");
        if (csv.validity.compareTo(MAXIMUM_CSV_VALIDITY) > 0) {
            throw new IllegalArgumentException(
                    "csv.validity must not exceed " + MAXIMUM_CSV_VALIDITY);
        }
        if (cache.maximumEntryBytes > cache.maximumBytes) {
            throw new IllegalArgumentException(
                    "cache.maximumEntryBytes must not exceed cache.maximumBytes");
        }
        if (cache.maximumEntryBytes > result.maximumBytes) {
            throw new IllegalArgumentException(
                    "cache.maximumEntryBytes must not exceed result.maximumBytes");
        }
        long resultCellLimit = Math.multiplyExact(
                (long) result.maximumRows, result.maximumColumns);
        if (cache.maximumEntryCells > resultCellLimit) {
            throw new IllegalArgumentException(
                    "cache.maximumEntryCells must not exceed the result cell limit");
        }
        if (dashboard.maximumUniqueDatasets > dashboard.maximumWidgets) {
            throw new IllegalArgumentException(
                    "dashboard.maximumUniqueDatasets must not exceed dashboard.maximumWidgets");
        }
        if (request.concurrency > dashboard.maximumUniqueDatasets) {
            throw new IllegalArgumentException(
                    "request.concurrency must not exceed dashboard.maximumUniqueDatasets");
        }
    }

    private static void requirePositive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireAtMost(long value, long maximum, String name) {
        if (value > maximum) {
            throw new IllegalArgumentException(name + " must not exceed " + maximum);
        }
    }

    public static final class Cache {

        private int ttlSeconds = 180;
        private long maximumBytes = MAXIMUM_CACHE_BYTES;
        private long maximumEntryBytes = MAXIMUM_CACHE_ENTRY_BYTES;
        private int maximumEntryCells = MAXIMUM_CACHE_ENTRY_CELLS;

        public int getTtlSeconds() {
            return ttlSeconds;
        }

        public void setTtlSeconds(int ttlSeconds) {
            this.ttlSeconds = ttlSeconds;
        }

        public long getMaximumBytes() {
            return maximumBytes;
        }

        public void setMaximumBytes(long maximumBytes) {
            this.maximumBytes = maximumBytes;
        }

        public long getMaximumEntryBytes() {
            return maximumEntryBytes;
        }

        public void setMaximumEntryBytes(long maximumEntryBytes) {
            this.maximumEntryBytes = maximumEntryBytes;
        }

        public int getMaximumEntryCells() {
            return maximumEntryCells;
        }

        public void setMaximumEntryCells(int maximumEntryCells) {
            this.maximumEntryCells = maximumEntryCells;
        }
    }

    public static final class Result {

        private int maximumRows = MAXIMUM_RESULT_ROWS;
        private int maximumColumns = MAXIMUM_RESULT_COLUMNS;
        private int maximumStringLength = MAXIMUM_RESULT_STRING_LENGTH;
        private long maximumBytes = MAXIMUM_RESULT_BYTES;

        public int getMaximumRows() {
            return maximumRows;
        }

        public void setMaximumRows(int maximumRows) {
            this.maximumRows = maximumRows;
        }

        public int getMaximumColumns() {
            return maximumColumns;
        }

        public void setMaximumColumns(int maximumColumns) {
            this.maximumColumns = maximumColumns;
        }

        public int getMaximumStringLength() {
            return maximumStringLength;
        }

        public void setMaximumStringLength(int maximumStringLength) {
            this.maximumStringLength = maximumStringLength;
        }

        public long getMaximumBytes() {
            return maximumBytes;
        }

        public void setMaximumBytes(long maximumBytes) {
            this.maximumBytes = maximumBytes;
        }
    }

    public static final class Dashboard {

        private int maximumWidgets = MAXIMUM_DASHBOARD_WIDGETS;
        private int maximumFilters = MAXIMUM_DASHBOARD_FILTERS;
        private int maximumUniqueDatasets = MAXIMUM_DASHBOARD_DATASETS;

        public int getMaximumWidgets() {
            return maximumWidgets;
        }

        public void setMaximumWidgets(int maximumWidgets) {
            this.maximumWidgets = maximumWidgets;
        }

        public int getMaximumFilters() {
            return maximumFilters;
        }

        public void setMaximumFilters(int maximumFilters) {
            this.maximumFilters = maximumFilters;
        }

        public int getMaximumUniqueDatasets() {
            return maximumUniqueDatasets;
        }

        public void setMaximumUniqueDatasets(int maximumUniqueDatasets) {
            this.maximumUniqueDatasets = maximumUniqueDatasets;
        }
    }

    public static final class Request {

        private int concurrency = MAXIMUM_REQUEST_CONCURRENCY;

        public int getConcurrency() {
            return concurrency;
        }

        public void setConcurrency(int concurrency) {
            this.concurrency = concurrency;
        }
    }

    public static final class Csv {

        private Duration validity = MAXIMUM_CSV_VALIDITY;

        public Duration getValidity() {
            return validity;
        }

        public void setValidity(Duration validity) {
            this.validity = Objects.requireNonNull(validity, "validity");
        }
    }
}
