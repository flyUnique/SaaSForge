package io.saasforge.metadatarelease.core.application;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Immutable owned-runtime facts sealed into a confirmation preview; unavailable facts are never inferred. */
public record RuntimeImpact(Status status, List<Effect> effects) {
    public enum Status { KNOWN, NOT_APPLICABLE, UNAVAILABLE }
    public enum Field { ENABLED, DEFAULT_NAVIGATION, AGENT_ALIASES, CACHE_MODE,
        CACHE_LOCAL_TTL_MILLIS, CACHE_REDIS_TTL_MILLIS, CACHE_NEGATIVE_TTL_MILLIS, ACTIVE_INITIALIZATION_TEMPLATE }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = BooleanValue.class, name = "BOOLEAN"),
            @JsonSubTypes.Type(value = TextValue.class, name = "TEXT"),
            @JsonSubTypes.Type(value = MillisecondsValue.class, name = "MILLISECONDS"),
            @JsonSubTypes.Type(value = AbsentValue.class, name = "ABSENT"),
            @JsonSubTypes.Type(value = UnchangedValue.class, name = "UNCHANGED"),
            @JsonSubTypes.Type(value = UnavailableValue.class, name = "UNAVAILABLE")})
    public sealed interface Value permits BooleanValue, TextValue, MillisecondsValue, AbsentValue, UnchangedValue, UnavailableValue { }
    public record BooleanValue(boolean value) implements Value { }
    public record TextValue(String value) implements Value {
        public TextValue { if (value == null || value.isBlank() || value.length() > 128) throw invalid(); }
    }
    public record MillisecondsValue(String value) implements Value {
        public MillisecondsValue {
            if (value == null || !value.matches("0|[1-9][0-9]{0,18}")) throw invalid();
            try { Long.parseLong(value); } catch (NumberFormatException failure) { throw invalid(); }
        }
    }
    public record AbsentValue() implements Value { }
    public record UnchangedValue() implements Value { }
    public record UnavailableValue() implements Value { }
    public record Effect(Field field, Value before, Value proposed) {
        public Effect {
            Objects.requireNonNull(field); Objects.requireNonNull(before); Objects.requireNonNull(proposed);
            if (field == Field.AGENT_ALIASES) {
                if (!(before instanceof UnavailableValue) || !(proposed instanceof UnchangedValue)) throw invalid();
            } else { requireType(field, before); requireType(field, proposed);
                if (field == Field.ACTIVE_INITIALIZATION_TEMPLATE && ((before instanceof TextValue text && text.value().length() > 120)
                        || (proposed instanceof TextValue proposedText && proposedText.value().length() > 120))) throw invalid();
            }
        }
        private static void requireType(Field field, Value value) {
            if (value instanceof AbsentValue || value instanceof UnavailableValue) return;
            boolean valid = switch (field) {
                case ENABLED, DEFAULT_NAVIGATION -> value instanceof BooleanValue;
                case CACHE_MODE, ACTIVE_INITIALIZATION_TEMPLATE -> value instanceof TextValue;
                case CACHE_LOCAL_TTL_MILLIS, CACHE_REDIS_TTL_MILLIS, CACHE_NEGATIVE_TTL_MILLIS -> value instanceof MillisecondsValue;
                case AGENT_ALIASES -> false;
            };
            if (!valid) throw invalid();
        }
    }
    public RuntimeImpact {
        Objects.requireNonNull(status); effects = List.copyOf(effects);
        if ((status == Status.KNOWN) != !effects.isEmpty()) throw invalid();
        var fields = new HashSet<Field>();
        for (var effect : effects) if (!fields.add(effect.field())) throw invalid();
    }
    public static RuntimeImpact known(Effect... effects) { return new RuntimeImpact(Status.KNOWN, List.of(effects)); }
    public static RuntimeImpact unavailable() { return new RuntimeImpact(Status.UNAVAILABLE, List.of()); }
    public static RuntimeImpact notApplicable() { return new RuntimeImpact(Status.NOT_APPLICABLE, List.of()); }
    public boolean available() {
        return status != Status.UNAVAILABLE && effects.stream().noneMatch(effect -> effect.field() != Field.AGENT_ALIASES
                && (effect.before() instanceof UnavailableValue || effect.proposed() instanceof UnavailableValue));
    }
    public static Value enabled(Boolean value) { return value == null ? new AbsentValue() : new BooleanValue(value); }
    public static Effect enabled(Boolean before, Boolean proposed) { return new Effect(Field.ENABLED, enabled(before), enabled(proposed)); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("METADATA_APPLICATION_RUNTIME_IMPACT_INVALID"); }
}
