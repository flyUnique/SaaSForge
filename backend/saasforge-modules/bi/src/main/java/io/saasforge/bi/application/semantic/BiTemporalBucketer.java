package io.saasforge.bi.application.semantic;

import io.saasforge.bi.domain.semantic.BiAnalysisTimeZone;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

public final class BiTemporalBucketer {

    private final ZoneId analysisZone;
    private final TemporalSemantics semantics;

    public BiTemporalBucketer(String analysisTimeZone, TemporalSemantics semantics) {
        this.analysisZone = BiAnalysisTimeZone.requireIanaZone(analysisTimeZone);
        this.semantics = Objects.requireNonNull(semantics, "semantics");
        if (semantics != TemporalSemantics.ISO_V1) {
            throw new IllegalArgumentException("unsupported temporal semantics");
        }
    }

    public LocalDate bucket(Object value, TimeGranularity granularity) {
        if (value == null || granularity == null) {
            throw new IllegalArgumentException("value and granularity are required");
        }
        if (semantics != TemporalSemantics.ISO_V1) {
            throw new IllegalArgumentException("unsupported temporal semantics");
        }
        LocalDate localDate;
        if (value instanceof Instant instant) {
            localDate = instant.atZone(analysisZone).toLocalDate();
        } else if (value instanceof LocalDate date) {
            localDate = date;
        } else if (value instanceof LocalDateTime) {
            throw new IllegalArgumentException("offset-free LocalDateTime is not supported");
        } else {
            throw new IllegalArgumentException("unsupported temporal value");
        }
        return switch (granularity) {
            case DAY -> localDate;
            case WEEK -> localDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> localDate.withDayOfMonth(1);
            case QUARTER -> LocalDate.of(
                    localDate.getYear(), ((localDate.getMonthValue() - 1) / 3) * 3 + 1, 1);
            case YEAR -> LocalDate.of(localDate.getYear(), 1, 1);
        };
    }

}
