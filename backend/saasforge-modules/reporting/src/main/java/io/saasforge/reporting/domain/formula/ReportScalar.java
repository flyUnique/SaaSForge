package io.saasforge.reporting.domain.formula;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ReportScalar.NullValue.class, name = "NULL"),
        @JsonSubTypes.Type(value = ReportScalar.NumberValue.class, name = "NUMBER"),
        @JsonSubTypes.Type(value = ReportScalar.TextValue.class, name = "TEXT"),
        @JsonSubTypes.Type(value = ReportScalar.BooleanValue.class, name = "BOOLEAN"),
        @JsonSubTypes.Type(value = ReportScalar.DateValue.class, name = "DATE"),
        @JsonSubTypes.Type(value = ReportScalar.DateTimeValue.class, name = "DATETIME"),
        @JsonSubTypes.Type(value = ReportScalar.ErrorValue.class, name = "ERROR")
})
public sealed interface ReportScalar permits ReportScalar.NullValue, ReportScalar.NumberValue,
        ReportScalar.TextValue, ReportScalar.BooleanValue, ReportScalar.DateValue,
        ReportScalar.DateTimeValue, ReportScalar.ErrorValue {

    ReportValueType type();

    static ReportScalar nullValue() { return new NullValue(); }
    static ReportScalar number(String value) { return new NumberValue(new BigDecimal(value)); }
    static ReportScalar text(String value) { return new TextValue(value); }
    static ReportScalar bool(boolean value) { return new BooleanValue(value); }
    static ReportScalar date(String value) { return new DateValue(LocalDate.parse(value)); }
    static ReportScalar dateTime(String value) { return new DateTimeValue(Instant.parse(value)); }

    static ReportScalar fromUntyped(Object value) {
        if (value == null) return nullValue();
        if (value instanceof Float || value instanceof Double) {
            throw new IllegalArgumentException("floating point values are not supported");
        }
        if (value instanceof BigDecimal decimal) return new NumberValue(decimal);
        if (value instanceof String text) return new TextValue(text);
        if (value instanceof Boolean bool) return new BooleanValue(bool);
        if (value instanceof LocalDate date) return new DateValue(date);
        if (value instanceof Instant instant) return new DateTimeValue(instant);
        throw new IllegalArgumentException("unsupported scalar value type: " + value.getClass().getName());
    }

    record NullValue() implements ReportScalar {
        @Override public ReportValueType type() { return ReportValueType.NULL; }
    }

    record NumberValue(BigDecimal value) implements ReportScalar {
        public NumberValue {
            value = Objects.requireNonNull(value, "value").stripTrailingZeros();
            if (value.signum() == 0) value = BigDecimal.ZERO;
        }
        @Override public ReportValueType type() { return ReportValueType.NUMBER; }
    }

    record TextValue(String value) implements ReportScalar {
        public TextValue { value = Objects.requireNonNull(value, "value"); }
        @Override public ReportValueType type() { return ReportValueType.TEXT; }
    }

    record BooleanValue(Boolean value) implements ReportScalar {
        public BooleanValue { value = Objects.requireNonNull(value, "value"); }
        @Override public ReportValueType type() { return ReportValueType.BOOLEAN; }
    }

    record DateValue(LocalDate value) implements ReportScalar {
        public DateValue { value = Objects.requireNonNull(value, "value"); }
        @Override public ReportValueType type() { return ReportValueType.DATE; }
    }

    record DateTimeValue(Instant value) implements ReportScalar {
        public DateTimeValue { value = Objects.requireNonNull(value, "value"); }
        @Override public ReportValueType type() { return ReportValueType.DATETIME; }
    }

    record ErrorValue(String code, String message) implements ReportScalar {
        public ErrorValue {
            code = Objects.requireNonNull(code, "code");
            message = Objects.requireNonNull(message, "message");
        }
        @Override public ReportValueType type() { return ReportValueType.ERROR; }
    }
}
