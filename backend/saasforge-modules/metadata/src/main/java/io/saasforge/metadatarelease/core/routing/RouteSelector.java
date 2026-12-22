package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.StableBucket;
import io.saasforge.metadatarelease.core.routing.RouteModels.Candidate;
import io.saasforge.metadatarelease.core.routing.RouteModels.Condition;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.Dimension;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.routing.RouteModels.Kind;
import io.saasforge.metadatarelease.core.routing.RouteModels.Operator;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Rule;
import io.saasforge.metadatarelease.core.routing.RouteModels.Selection;
import io.saasforge.metadatarelease.core.routing.RouteModels.ValueType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class RouteSelector {
    private final PortableArtifactJson json = new PortableArtifactJson();

    public void validate(Descriptor descriptor, Policy policy) {
        if (!descriptor.bucketDimensions().contains(policy.bucketDimension())) throw RouteChecks.bad("Unsupported bucket dimension");
        var dimensions = dimensions(descriptor);
        var bucket = dimensions.get(policy.bucketDimension());
        if (bucket == null || bucket.type() != ValueType.STRING) throw RouteChecks.bad("Bucket dimension must be a registered stable string");
        int[] count = {0};
        validateCondition(policy.excluded(), dimensions, 1, count);
        Set<String> keys = new HashSet<>();
        for (Rule rule : policy.rules()) {
            if (!keys.add(rule.key())) throw RouteChecks.bad("Duplicate rule key");
            validateCondition(rule.condition(), dimensions, 1, count);
            Set<RouteModels.VersionReference> versions = new HashSet<>();
            int total = 0;
            for (Candidate candidate : rule.candidates()) {
                if (!versions.add(candidate.reference())) throw RouteChecks.bad("Duplicate candidate version");
                total += candidate.basisPoints();
            }
            if (policy.stableVersion() == null && (rule.condition() == null || total != 10000)) throw RouteChecks.bad("A route without a baseline requires an explicit fully allocated audience");
            if (total > 10000) throw RouteChecks.bad("Candidate allocations exceed 10000 basis points");
        }
    }

    public Selection select(Descriptor descriptor, Policy policy, MetadataIdentity identity, String environment,
                            Long tenantId, Map<String, Object> values) {
        validate(descriptor, policy);
        var dimensions = dimensions(descriptor);
        values.forEach((key, value) -> {
            Dimension dimension = dimensions.get(key);
            if (dimension == null || value == null || !validActual(dimension.type(), value)) throw RouteChecks.bad("Invalid trusted dimension value");
        });
        if (policy.excluded() != null && matches(policy.excluded(), dimensions, values)) return stable(policy, null, "EXCLUDED", null);
        Object subject = values.get(policy.bucketDimension());
        if (subject == null) throw RouteChecks.unavailable("BUCKET_SUBJECT_MISSING");
        // Revision and allocation thresholds are deliberately absent: expanding a candidate preserves its buckets.
        int bucket = StableBucket.of(json, List.of(environment, identity.toString(), tenantId.toString(),
                identity.resourceType(), identity.resourceKey(), policy.bucketDimension(), subject.toString(), policy.salt()));
        for (Rule rule : policy.rules()) {
            if (rule.condition() == null || matches(rule.condition(), dimensions, values)) {
                int end = 0;
                for (Candidate candidate : rule.candidates()) {
                    end += candidate.basisPoints();
                    if (bucket < end) return new Selection(candidate.reference(), rule.key(), "CANDIDATE", bucket);
                }
                return stable(policy, rule.key(), "RULE_REMAINDER", bucket);
            }
        }
        return stable(policy, null, "STABLE", bucket);
    }

    private static Selection stable(Policy policy, String rule, String reason, Integer bucket) {
        if (policy.stableVersion() == null) throw RouteChecks.unavailable("STABLE_VERSION_MISSING");
        return new Selection(policy.stableVersion(), rule, reason, bucket);
    }

    private static Map<String, Dimension> dimensions(Descriptor descriptor) {
        return descriptor.dimensions().stream().collect(Collectors.toUnmodifiableMap(Dimension::key, Function.identity()));
    }
    private static void validateCondition(Condition condition, Map<String, Dimension> dimensions, int depth, int[] count) {
        if (condition == null) return;
        if (depth > 4 || ++count[0] > 64) throw RouteChecks.bad("Condition complexity exceeds bounds");
        if (condition.kind() != Kind.PREDICATE) {
            if (condition.children().isEmpty() || condition.dimension() != null || condition.operator() != null || !condition.values().isEmpty()) throw RouteChecks.bad("Invalid condition group");
            condition.children().forEach(child -> validateCondition(child, dimensions, depth + 1, count));
            return;
        }
        if (condition.dimension() == null || condition.operator() == null) throw RouteChecks.bad("Predicate dimension and operator are required");
        Dimension dimension = dimensions.get(condition.dimension());
        if (dimension == null || !dimension.operators().contains(condition.operator()) || !condition.children().isEmpty()) throw RouteChecks.bad("Unregistered dimension or operator");
        if (condition.values().isEmpty() || (condition.operator() != Operator.IN && condition.values().size() != 1)) throw RouteChecks.bad("Invalid predicate operand count");
        if (dimension.type() == ValueType.STRING_SET && condition.operator() != Operator.CONTAINS) throw RouteChecks.bad("Set dimension requires CONTAINS");
        if (condition.operator() == Operator.CONTAINS && dimension.type() != ValueType.STRING_SET) throw RouteChecks.bad("CONTAINS requires set dimension");
        if (Set.of(Operator.LT, Operator.LTE, Operator.GT, Operator.GTE).contains(condition.operator()) && dimension.type() != ValueType.NUMBER && dimension.type() != ValueType.INSTANT) throw RouteChecks.bad("Ordering requires number or instant");
        condition.values().forEach(value -> parse(dimension.type(), value));
    }
    private static boolean matches(Condition condition, Map<String, Dimension> dimensions, Map<String, Object> values) {
        if (condition.kind() == Kind.ALL) return condition.children().stream().allMatch(child -> matches(child, dimensions, values));
        if (condition.kind() == Kind.ANY) return condition.children().stream().anyMatch(child -> matches(child, dimensions, values));
        Object actual = values.get(condition.dimension());
        if (actual == null) return false;
        var type = dimensions.get(condition.dimension()).type();
        Object expected = parse(type, condition.values().getFirst());
        if (condition.operator() == Operator.CONTAINS) return ((Set<?>) actual).contains(expected);
        if (condition.operator() == Operator.IN) return condition.values().stream().map(v -> parse(type, v)).anyMatch(v -> compare(type, actual, v) == 0);
        int comparison = compare(type, actual, expected);
        return switch (condition.operator()) {
            case EQ -> comparison == 0;
            case LT -> comparison < 0;
            case LTE -> comparison <= 0;
            case GT -> comparison > 0;
            case GTE -> comparison >= 0;
            default -> false;
        };
    }
    private static int compare(ValueType type, Object actual, Object expected) {
        return switch (type) {
            case NUMBER -> ((BigDecimal) actual).compareTo((BigDecimal) expected);
            case INSTANT -> ((Instant) actual).compareTo((Instant) expected);
            default -> actual.equals(expected) ? 0 : 1;
        };
    }
    private static Object parse(ValueType type, String value) {
        RouteChecks.text(value, 256, "condition value");
        try {
            return switch (type) {
                case NUMBER -> new BigDecimal(value);
                case INSTANT -> Instant.parse(value);
                case BOOLEAN -> {
                    if (!value.equals("true") && !value.equals("false")) throw RouteChecks.bad("Boolean must be true or false");
                    yield Boolean.valueOf(value);
                }
                default -> value;
            };
        } catch (NumberFormatException | DateTimeParseException exception) { throw RouteChecks.bad("Invalid typed condition value"); }
    }
    private static boolean validActual(ValueType type, Object value) {
        return switch (type) {
            case STRING -> value instanceof String string && !string.isBlank() && string.length() <= 256;
            case NUMBER -> value instanceof BigDecimal;
            case BOOLEAN -> value instanceof Boolean;
            case INSTANT -> value instanceof Instant;
            case STRING_SET -> value instanceof Set<?> set && set.size() <= 256 && set.stream().allMatch(v -> v instanceof String string && string.length() <= 256);
        };
    }
}
