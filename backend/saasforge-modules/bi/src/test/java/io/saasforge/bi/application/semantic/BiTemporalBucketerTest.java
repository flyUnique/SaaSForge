package io.saasforge.bi.application.semantic;

import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiTemporalBucketerTest {

    @Test
    void hongKongInstantUsesAllIsoV1Granularities() {
        BiTemporalBucketer bucketer = new BiTemporalBucketer(
                "Asia/Hong_Kong", TemporalSemantics.ISO_V1);
        Instant instant = Instant.parse("2026-05-17T16:30:00Z");

        assertThat(bucketer.bucket(instant, TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2026-05-18"));
        assertThat(bucketer.bucket(instant, TimeGranularity.WEEK))
                .isEqualTo(LocalDate.parse("2026-05-18"));
        assertThat(bucketer.bucket(instant, TimeGranularity.MONTH))
                .isEqualTo(LocalDate.parse("2026-05-01"));
        assertThat(bucketer.bucket(instant, TimeGranularity.QUARTER))
                .isEqualTo(LocalDate.parse("2026-04-01"));
        assertThat(bucketer.bucket(instant, TimeGranularity.YEAR))
                .isEqualTo(LocalDate.parse("2026-01-01"));
    }

    @Test
    void sundayAtHongKongMidnightStartsNextIsoWeek() {
        BiTemporalBucketer bucketer = new BiTemporalBucketer(
                "Asia/Hong_Kong", TemporalSemantics.ISO_V1);

        assertThat(bucketer.bucket(
                Instant.parse("2026-01-04T16:00:00Z"), TimeGranularity.WEEK))
                .isEqualTo(LocalDate.parse("2026-01-05"));
    }

    @Test
    void isoYearBoundaryLeapDayQuarterAndYearAreDeterministic() {
        BiTemporalBucketer bucketer = new BiTemporalBucketer(
                "UTC", TemporalSemantics.ISO_V1);

        assertThat(bucketer.bucket(LocalDate.parse("2021-01-01"), TimeGranularity.WEEK))
                .isEqualTo(LocalDate.parse("2020-12-28"));
        assertThat(bucketer.bucket(LocalDate.parse("2024-02-29"), TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2024-02-29"));
        assertThat(bucketer.bucket(LocalDate.parse("2024-02-29"), TimeGranularity.QUARTER))
                .isEqualTo(LocalDate.parse("2024-01-01"));
        assertThat(bucketer.bucket(LocalDate.parse("2024-02-29"), TimeGranularity.YEAR))
                .isEqualTo(LocalDate.parse("2024-01-01"));
    }

    @Test
    void dateIsNeverConvertedAndDstUsesTheExplicitZone() {
        BiTemporalBucketer newYork = new BiTemporalBucketer(
                "America/New_York", TemporalSemantics.ISO_V1);

        assertThat(newYork.bucket(LocalDate.parse("2026-03-08"), TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2026-03-08"));
        assertThat(newYork.bucket(
                Instant.parse("2026-03-08T04:30:00Z"), TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2026-03-07"));
        assertThat(newYork.bucket(
                Instant.parse("2026-03-08T07:30:00Z"), TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2026-03-08"));
    }

    @Test
    void bucketingNeverReadsTheJvmDefaultZone() {
        TimeZone original = TimeZone.getDefault();
        try {
            BiTemporalBucketer bucketer = new BiTemporalBucketer(
                    "Asia/Hong_Kong", TemporalSemantics.ISO_V1);
            Instant instant = Instant.parse("2026-01-01T16:00:00Z");
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("America/Los_Angeles")));
            LocalDate first = bucketer.bucket(instant, TimeGranularity.DAY);
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Pacific/Auckland")));
            LocalDate second = bucketer.bucket(instant, TimeGranularity.DAY);

            assertThat(first).isEqualTo(LocalDate.parse("2026-01-02"));
            assertThat(second).isEqualTo(first);
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void invalidZoneNullRulesAndOffsetFreeDatetimeFailClosed() {
        assertThatThrownBy(() -> new BiTemporalBucketer(
                "Not/A_Zone", TemporalSemantics.ISO_V1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiTemporalBucketer("UTC", null))
                .isInstanceOf(NullPointerException.class);

        BiTemporalBucketer bucketer = new BiTemporalBucketer(
                "UTC", TemporalSemantics.ISO_V1);
        assertThatThrownBy(() -> bucketer.bucket(null, TimeGranularity.DAY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucketer.bucket(Instant.EPOCH, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucketer.bucket(
                LocalDateTime.parse("2026-01-01T00:00:00"), TimeGranularity.DAY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bucketerUsesOnlyExplicitAvailableIanaZoneIds() {
        BiTemporalBucketer london = new BiTemporalBucketer(
                "Europe/London", TemporalSemantics.ISO_V1);
        assertThat(london.bucket(
                Instant.parse("2026-06-01T23:30:00Z"), TimeGranularity.DAY))
                .isEqualTo(LocalDate.parse("2026-06-02"));

        for (String fixedOrCustomOffset : new String[]{
                "+08:00", "GMT+08:00", "UTC+08:00", "America/Coyhaique"}) {
            assertThatThrownBy(() -> new BiTemporalBucketer(
                    fixedOrCustomOffset, TemporalSemantics.ISO_V1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("IANA Zone ID");
        }
    }
}
