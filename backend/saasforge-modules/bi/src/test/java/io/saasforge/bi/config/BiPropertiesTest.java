package io.saasforge.bi.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiPropertiesTest {

    @Test
    void approvedDefaultsAreSafeAndValid() {
        BiProperties properties = new BiProperties();

        assertThat(properties.getCache().getTtlSeconds()).isEqualTo(180);
        assertThat(properties.getCache().getMaximumBytes()).isEqualTo(64L * 1024 * 1024);
        assertThat(properties.getCache().getMaximumEntryBytes()).isEqualTo(4L * 1024 * 1024);
        assertThat(properties.getCache().getMaximumEntryCells()).isEqualTo(50_000);
        assertThat(properties.getResult().getMaximumRows()).isEqualTo(10_000);
        assertThat(properties.getResult().getMaximumColumns()).isEqualTo(64);
        assertThat(properties.getResult().getMaximumStringLength()).isEqualTo(4_096);
        assertThat(properties.getResult().getMaximumBytes()).isEqualTo(16L * 1024 * 1024);
        assertThat(properties.getDashboard().getMaximumWidgets()).isEqualTo(50);
        assertThat(properties.getDashboard().getMaximumFilters()).isEqualTo(20);
        assertThat(properties.getDashboard().getMaximumUniqueDatasets()).isEqualTo(20);
        assertThat(properties.getRequest().getConcurrency()).isEqualTo(4);
        assertThat(properties.getCsv().getValidity()).isEqualTo(Duration.ofHours(1));

        properties.validate();
    }

    @Test
    void rejectsUnsafeCacheAndDashboardLimits() {
        BiProperties properties = new BiProperties();
        properties.getCache().setMaximumBytes(0);

        assertThatThrownBy(properties::validate)
                .hasMessage("cache.maximumBytes must be positive");
    }

    @Test
    void cacheTtlMustStayWithinApprovedBoundary() {
        BiProperties properties = new BiProperties();
        properties.getCache().setTtlSeconds(59);
        assertThatThrownBy(properties::validate)
                .hasMessage("cache.ttlSeconds must be between 60 and 300");

        properties.getCache().setTtlSeconds(301);
        assertThatThrownBy(properties::validate)
                .hasMessage("cache.ttlSeconds must be between 60 and 300");

        properties.getCache().setTtlSeconds(60);
        properties.validate();
        properties.getCache().setTtlSeconds(300);
        properties.validate();
    }

    @Test
    void rejectsNonPositiveLimitsAcrossAllGroups() {
        assertInvalid(properties -> properties.getCache().setMaximumEntryBytes(0),
                "cache.maximumEntryBytes must be positive");
        assertInvalid(properties -> properties.getCache().setMaximumEntryCells(0),
                "cache.maximumEntryCells must be positive");
        assertInvalid(properties -> properties.getResult().setMaximumRows(0),
                "result.maximumRows must be positive");
        assertInvalid(properties -> properties.getResult().setMaximumColumns(0),
                "result.maximumColumns must be positive");
        assertInvalid(properties -> properties.getResult().setMaximumStringLength(0),
                "result.maximumStringLength must be positive");
        assertInvalid(properties -> properties.getResult().setMaximumBytes(0),
                "result.maximumBytes must be positive");
        assertInvalid(properties -> properties.getDashboard().setMaximumWidgets(0),
                "dashboard.maximumWidgets must be positive");
        assertInvalid(properties -> properties.getDashboard().setMaximumFilters(0),
                "dashboard.maximumFilters must be positive");
        assertInvalid(properties -> properties.getDashboard().setMaximumUniqueDatasets(0),
                "dashboard.maximumUniqueDatasets must be positive");
        assertInvalid(properties -> properties.getRequest().setConcurrency(0),
                "request.concurrency must be positive");
        assertInvalid(properties -> properties.getCsv().setValidity(Duration.ZERO),
                "csv.validity must be positive");
    }

    @Test
    void rejectsRelationallyUnsafeLimits() {
        assertInvalid(properties -> properties.getCache().setMaximumBytes(1024),
                "cache.maximumEntryBytes must not exceed cache.maximumBytes");
        assertInvalid(properties -> properties.getResult().setMaximumBytes(1024),
                "cache.maximumEntryBytes must not exceed result.maximumBytes");
        assertInvalid(properties -> properties.getResult().setMaximumRows(700),
                "cache.maximumEntryCells must not exceed the result cell limit");
        assertInvalid(properties -> properties.getDashboard().setMaximumWidgets(10),
                "dashboard.maximumUniqueDatasets must not exceed dashboard.maximumWidgets");
        assertInvalid(properties -> properties.getDashboard().setMaximumUniqueDatasets(3),
                "request.concurrency must not exceed dashboard.maximumUniqueDatasets");
    }

    @Test
    void rejectsLimitsAboveApprovedSafetyCaps() {
        assertInvalid(properties -> properties.getCache().setMaximumBytes(64L * 1024 * 1024 + 1),
                "cache.maximumBytes must not exceed 67108864");
        assertInvalid(properties -> properties.getCache().setMaximumEntryBytes(4L * 1024 * 1024 + 1),
                "cache.maximumEntryBytes must not exceed 4194304");
        assertInvalid(properties -> properties.getCache().setMaximumEntryCells(50_001),
                "cache.maximumEntryCells must not exceed 50000");
        assertInvalid(properties -> properties.getResult().setMaximumRows(10_001),
                "result.maximumRows must not exceed 10000");
        assertInvalid(properties -> properties.getResult().setMaximumColumns(65),
                "result.maximumColumns must not exceed 64");
        assertInvalid(properties -> properties.getResult().setMaximumStringLength(4_097),
                "result.maximumStringLength must not exceed 4096");
        assertInvalid(properties -> properties.getResult().setMaximumBytes(16L * 1024 * 1024 + 1),
                "result.maximumBytes must not exceed 16777216");
        assertInvalid(properties -> properties.getDashboard().setMaximumWidgets(51),
                "dashboard.maximumWidgets must not exceed 50");
        assertInvalid(properties -> properties.getDashboard().setMaximumFilters(21),
                "dashboard.maximumFilters must not exceed 20");
        assertInvalid(properties -> properties.getDashboard().setMaximumUniqueDatasets(21),
                "dashboard.maximumUniqueDatasets must not exceed 20");
        assertInvalid(properties -> properties.getRequest().setConcurrency(5),
                "request.concurrency must not exceed 4");
        assertInvalid(properties -> properties.getCsv().setValidity(Duration.ofHours(1).plusSeconds(1)),
                "csv.validity must not exceed PT1H");
    }

    private static void assertInvalid(
            java.util.function.Consumer<BiProperties> mutation,
            String expectedMessage
    ) {
        BiProperties properties = new BiProperties();
        mutation.accept(properties);
        assertThatThrownBy(properties::validate).hasMessage(expectedMessage);
    }
}
