package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import io.saasforge.metadatarelease.core.routing.RouteModels.Candidate;
import io.saasforge.metadatarelease.core.routing.RouteModels.Condition;
import io.saasforge.metadatarelease.core.routing.RouteModels.Descriptor;
import io.saasforge.metadatarelease.core.routing.RouteModels.Dimension;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteModels.Kind;
import io.saasforge.metadatarelease.core.routing.RouteModels.Operator;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Rule;
import io.saasforge.metadatarelease.core.routing.RouteModels.ValueType;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RouteSelectorTest {
    private final RouteSelector selector = new RouteSelector();
    private final Descriptor descriptor = new Descriptor("TEST", "Test", true, List.of(
            new Dimension("tenant", "Tenant", ValueType.STRING, List.of(Operator.EQ, Operator.IN)),
            new Dimension("channel", "Channel", ValueType.STRING, List.of(Operator.EQ)),
            new Dimension("score", "Score", ValueType.NUMBER, List.of(Operator.GTE))), List.of("tenant"), java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT, MetadataScope.GLOBAL));
    private final MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "same");

    @Test
    void orderedAndOrRulesStopAtFirstMatchingRuleEvenWhenAllocationFallsBack() {
        var condition = new Condition(Kind.ALL, List.of(eq("channel", "verified"),
                new Condition(Kind.ANY, List.of(eq("tenant", "17"), eq("tenant", "18")), null, null, List.of())), null, null, List.of());
        var policy = policy(null, List.of(new Rule("first", condition, List.of(new Candidate(VersionReference.nativeVersion("v3"), 10000))),
                new Rule("second", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 10000)))));
        assertThat(selector.select(descriptor, policy, identity, "test", 17L,
                Map.of("tenant", "17", "channel", "verified")).reference().version()).isEqualTo("v3");
        assertThat(selector.select(descriptor, policy, identity, "test", 17L, Map.of("tenant", "17")).reference().version()).isEqualTo("v2");
        var zero = policy(null, List.of(new Rule("zero", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 0))),
                new Rule("second", null, List.of(new Candidate(VersionReference.nativeVersion("v3"), 10000)))));
        assertThat(selector.select(descriptor, zero, identity, "test", 17L, Map.of("tenant", "17")).ruleKey()).isEqualTo("zero");
    }

    @Test
    void exclusionPrecedesRulesAndMissingDimensionNeverMatches() {
        var policy = policy(eq("tenant", "17"), List.of(new Rule("trial", eq("channel", "verified"), List.of(new Candidate(VersionReference.nativeVersion("v2"), 10000)))));
        assertThat(selector.select(descriptor, policy, identity, "test", 17L, Map.of("tenant", "17", "channel", "verified")).reason()).isEqualTo("EXCLUDED");
        assertThat(selector.select(descriptor, policy, identity, "test", 18L, Map.of("tenant", "18")).reference().version()).isEqualTo("v1");
    }

    @Test
    void disjointCandidatesAndSingleCandidateExpansionKeepExistingAssignments() {
        int first = 0; int second = 0; int stable = 0;
        var multi = policy(null, List.of(new Rule("all", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 2500), new Candidate(VersionReference.nativeVersion("v3"), 2500)))));
        var small = policy(null, List.of(new Rule("all", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 1000)))));
        var large = policy(null, List.of(new Rule("all", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 5000)))));
        for (long id = 1; id <= 2000; id++) {
            var attrs = Map.<String, Object>of("tenant", Long.toString(id));
            var result = selector.select(descriptor, multi, identity, "test", id, attrs);
            if (result.reference().version().equals("v2")) first++; else if (result.reference().version().equals("v3")) second++; else stable++;
            if (selector.select(descriptor, small, identity, "test", id, attrs).reference().version().equals("v2")) {
                assertThat(selector.select(descriptor, large, identity, "test", id, attrs).reference().version()).isEqualTo("v2");
            }
        }
        assertThat(first).isBetween(400, 600); assertThat(second).isBetween(400, 600); assertThat(stable).isBetween(850, 1150);
    }

    @Test
    void rejectsUnknownDimensionsBadOperatorsOverAllocationAndUntrustedTypes() {
        assertThatThrownBy(() -> selector.validate(descriptor, policy(null, List.of(new Rule("a", eq("arbitrary", "x"), List.of(new Candidate(VersionReference.nativeVersion("v2"), 10))))))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> selector.validate(descriptor, policy(null, List.of(new Rule("a", null, List.of(new Candidate(VersionReference.nativeVersion("v2"), 6000), new Candidate(VersionReference.nativeVersion("v3"), 5000))))))).isInstanceOf(RuntimeException.class);
        var typed = policy(null, List.of(new Rule("a", new Condition(Kind.PREDICATE, List.of(), "score", Operator.GTE, List.of("3")), List.of(new Candidate(VersionReference.nativeVersion("v2"), 10000)))));
        assertThatThrownBy(() -> selector.select(descriptor, typed, identity, "test", 17L, Map.of("tenant", "17", "score", "5"))).isInstanceOf(RuntimeException.class);
    }
    @Test
    void registeredNumberBooleanInstantAndSetPredicatesUseTheirDeclaredTypes() {
        var typed = new Descriptor("TEST", "Test", true, List.of(
                new Dimension("tenant", "Tenant", ValueType.STRING, List.of(Operator.EQ)),
                new Dimension("score", "Score", ValueType.NUMBER, List.of(Operator.GTE)),
                new Dimension("verified", "Verified", ValueType.BOOLEAN, List.of(Operator.EQ)),
                new Dimension("time", "Time", ValueType.INSTANT, List.of(Operator.LT)),
                new Dimension("groups", "Groups", ValueType.STRING_SET, List.of(Operator.CONTAINS))), List.of("tenant"), java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT, MetadataScope.GLOBAL));
        var all = new Condition(Kind.ALL, List.of(
                new Condition(Kind.PREDICATE, List.of(), "score", Operator.GTE, List.of("3.50")),
                eq("verified", "true"),
                new Condition(Kind.PREDICATE, List.of(), "time", Operator.LT, List.of("2026-10-01T00:00:00Z")),
                new Condition(Kind.PREDICATE, List.of(), "groups", Operator.CONTAINS, List.of("trial"))), null, null, List.of());
        var policy = policy(null, List.of(new Rule("typed", all, List.of(new Candidate(VersionReference.nativeVersion("v2"), 10000)))));
        var result = selector.select(typed, policy, identity, "test", 17L, Map.of("tenant", "17", "score", new java.math.BigDecimal("3.5"),
                "verified", true, "time", java.time.Instant.parse("2026-09-27T00:00:00Z"), "groups", java.util.Set.of("trial")));
        assertThat(result.reference().version()).isEqualTo("v2");
    }

    @Test
    void enforcesDepthNodeCountAndRequiredPredicateFields() {
        Condition tooDeep = eq("tenant", "17");
        for (int i = 0; i < 4; i++) tooDeep = new Condition(Kind.ALL, List.of(tooDeep), null, null, List.of());
        Condition deep = tooDeep;
        assertThatThrownBy(() -> selector.validate(descriptor, policy(deep, List.of()))).hasMessageContaining("complexity");
        var missing = new Condition(Kind.PREDICATE, List.of(), null, null, List.of("17"));
        assertThatThrownBy(() -> selector.validate(descriptor, policy(missing, List.of()))).hasMessageContaining("required");
        var group = new Condition(Kind.ALL, java.util.Collections.nCopies(16, eq("tenant", "17")), null, null, List.of());
        var tooMany = new Condition(Kind.ALL, java.util.Collections.nCopies(5, group), null, null, List.of());
        assertThatThrownBy(() -> selector.validate(descriptor, policy(tooMany, List.of()))).hasMessageContaining("complexity");
    }

    @Test
    void firstPublicationHasNoInventedBaselineAndOnlyExplicitAudienceCanExecute() {
        Policy[] policies = new Policy[1];
        org.assertj.core.api.Assertions.assertThatCode(() -> policies[0] = new Policy(null, "tenant", "first-publication", null, List.of(new Rule("pilot", eq("tenant", "17"), List.of(new Candidate(VersionReference.nativeVersion("v2"), 10000)))), null)).doesNotThrowAnyException();
        var policy = policies[0];
        assertThat(selector.select(descriptor, policy, identity, "test", 17L, Map.of("tenant", "17")).reference().version()).isEqualTo("v2");
        assertThatThrownBy(() -> selector.select(descriptor, policy, identity, "test", 18L, Map.of("tenant", "18")))
                .hasMessageContaining("unavailable");
    }

    private Policy policy(Condition excluded, List<Rule> rules) { return new Policy(VersionReference.nativeVersion("v1"), "tenant", "fixed-salt", excluded, rules, null); }
    private Condition eq(String key, String value) { return new Condition(Kind.PREDICATE, List.of(), key, Operator.EQ, List.of(value)); }
}
