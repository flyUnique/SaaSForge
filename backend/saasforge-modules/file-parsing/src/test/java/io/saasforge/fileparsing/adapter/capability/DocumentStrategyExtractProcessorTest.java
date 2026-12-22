package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.quality.QualityStrategyFixture;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.fileparsing.core.quality.QualityStrategyFixture.result;
import static io.saasforge.fileparsing.core.quality.QualityStrategyFixture.strategy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentStrategyExtractProcessorTest {
    @Test
    void qualityRejectionPersistsOriginalAttemptAndSelectsNextWithoutReplayingCompletedAttempts() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("", 801L));
        fixture.delegate("second", context -> result("good", 802L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("requiredPaths", List.of("/fields/value"))),
                strategy("two", "second", Map.of("requiredPaths", List.of("/fields/value")))));
        var selected = fixture.strategy.execute(context);
        assertThat(fixture.mapper.valueToTree(selected.safePayload()).at("/extractedCandidate/fields/value").asText()).isEqualTo("good");
        assertThat(selected.safePayload()).doesNotContainKey("_fileParseExtractionDecision");
        assertThat(selected.createdArtifactIds()).containsExactly(801L, 802L);
        fixture.strategy.execute(context);
        assertThat(fixture.calls).containsExactly("first", "second");
        var children = fixture.units.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "root-1");
        assertThat(children).hasSize(2).allSatisfy(child -> {
            assertThat(child.plan().processorCode()).isEqualTo("document.extraction-attempt");
            assertThat(child.plan().parentUnitCode()).isEqualTo("root-1");
            assertThat(child.result().path("_fileParseExtractionDecision").isObject()).isTrue();
        });
    }

    @Test
    void transportRetryStaysOnCurrentChildAndNeverAdvancesToAnotherStrategy() {
        var fixture = new QualityStrategyFixture();
        var executions = new AtomicInteger();
        fixture.delegate("first", context -> result("", 801L));
        fixture.delegate("second", context -> {
            if (executions.incrementAndGet() == 1) throw new FileParseStageExecutionException("OCR_TIMEOUT", true);
            return result("good", 802L);
        });
        fixture.delegate("third", context -> result("unexpected", 803L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                strategy("two", "second", Map.of("minimumFieldCount", 1)), strategy("three", "third", Map.of("minimumFieldCount", 1))));
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(FileParseStageExecutionException.class).hasMessage("OCR_TIMEOUT");
        assertThat(fixture.strategy.execute(context).createdArtifactIds()).containsExactly(801L, 802L);
        assertThat(fixture.calls).containsExactly("first", "second", "second");
    }

    @Test
    void scopePermissionAndUnknownFailuresCannotBecomeQualityFallback() {
        for (RuntimeException failure : List.of(new IllegalArgumentException("scope mismatch"), new SecurityException("forbidden"),
                new IllegalStateException("remote outcome unknown"))) {
            var fixture = new QualityStrategyFixture();
            fixture.delegate("first", context -> { throw failure; });
            fixture.delegate("second", context -> result("unexpected", 802L));
            var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                    strategy("two", "second", Map.of("minimumFieldCount", 1))));
            assertThatThrownBy(() -> fixture.strategy.execute(context)).isSameAs(failure);
            assertThat(fixture.calls).containsExactly("first");
        }
    }

    @Test
    void allQualityRejectionsBlockWithoutReturningASuccessCandidate() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("", 801L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1))));
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
            assertThat(failure).hasMessage("FILE_PARSE_EXTRACTION_QUALITY_REJECTED");
            assertThat(failure.retryable()).isFalse();
        });
        assertThat(fixture.units.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "root-1")).singleElement()
                .satisfies(child -> assertThat(child.result().at("/extractedCandidate/fields/value").asText()).isEmpty());
    }

    @Test
    void refusesUnpersistedChangedOrOtherAppRootBeforeAnyDelegateExecution() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("good", 801L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1))));
        for (var changed : List.of(
                new FileParseProcessorContext(7L, 11L, 9L, context.stageCode(), Map.of(), context.safeParameters(), context.workspace(), null, 41L),
                new FileParseProcessorContext(7L, 12L, 9L, context.stageCode(), context.safeInputs(), context.safeParameters(), context.workspace(), null, 41L),
                new FileParseProcessorContext(7L, 11L, 9L, context.stageCode(), context.safeInputs(), Map.of("strategies", List.of()), context.workspace(), null, 41L))) {
            assertThatThrownBy(() -> fixture.strategy.execute(changed)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(fixture.calls).isEmpty();
    }

    @Test
    void distinctAppsHaveIndependentAttemptsWithTheSameRootAndStrategyCodes() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("app-" + context.sourceAppId(), 801L));
        var strategies = List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)));
        var first = fixture.strategy.execute(fixture.context(11L, strategies));
        var second = fixture.strategy.execute(fixture.context(12L, strategies));
        assertThat(fixture.mapper.valueToTree(first.safePayload()).at("/extractedCandidate/fields/value").asText()).isEqualTo("app-11");
        assertThat(fixture.mapper.valueToTree(second.safePayload()).at("/extractedCandidate/fields/value").asText()).isEqualTo("app-12");
        assertThat(fixture.calls).hasSize(2);
    }

    @Test
    void preservesAllOriginalAttemptIssuesButReturnsOnlySelectedAttemptIssuesAcrossReuse() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> new io.saasforge.fileparsing.core.stage.FileParseProcessorResult(
                io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,
                result("", 801L).safePayload(), List.of(issue(91L, context))).withCreatedArtifactIds(List.of(801L)));
        fixture.delegate("second", context -> new io.saasforge.fileparsing.core.stage.FileParseProcessorResult(
                io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,
                result("good", 802L).safePayload(), List.of(issue(92L, context))).withCreatedArtifactIds(List.of(802L)));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                strategy("two", "second", Map.of("minimumFieldCount", 1))));
        assertThat(fixture.strategy.execute(context).issues()).extracting(value -> value.issueId()).containsExactly(92L);
        assertThat(fixture.strategy.execute(context).issues()).extracting(value -> value.issueId()).containsExactly(92L);
        assertThat(fixture.units.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "root-1"))
                .flatExtracting(unit -> unit.result().path("_fileParseUnitIssues").values())
                .extracting(value -> value.path("issueId").asLong()).containsExactly(91L, 92L);
    }

    @Test
    void staleGenerationExpiredLeaseCancelledParentAndChangedSourceWorkspaceFailBeforeRemoteWork() {
        for (String corruption : List.of("generation", "expired", "cancelled", "source")) {
            var fixture = new QualityStrategyFixture();
            fixture.delegate("first", context -> result("good", 801L));
            var original = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1))));
            var scope = new FileParseExecutionScope(7L, 11L, 9L);
            var root = fixture.units.findByRequest(scope).getFirst();
            var changed = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(root.unitId(), root.scope(), root.plan(),
                    corruption.equals("cancelled") ? io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.CANCELLED : root.state(),
                    corruption.equals("generation") ? 1L : root.generation(), root.attempt(),
                    corruption.equals("expired") ? QualityStrategyFixture.NOW.minusSeconds(1) : root.leaseUntil(),
                    null, null, List.of(), null, false);
            fixture.units.values.put(scope + ":root-1", changed);
            var context = original;
            if (corruption.equals("source")) {
                var before = original.workspace();
                var filtered = new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(before.request(), before.inputItems(),
                        List.of(), before.groups(), before.groupItems(), List.of(), List.of(), java.util.Optional.empty());
                context = new FileParseProcessorContext(7L, 11L, 9L, original.stageCode(), original.safeInputs(), original.safeParameters(), filtered, null, 41L);
            }
            var tested = context;
            assertThatThrownBy(() -> fixture.strategy.execute(tested)).isInstanceOf(IllegalArgumentException.class);
            assertThat(fixture.calls).isEmpty();
        }
    }

    @Test
    void missingExactDelegateVersionAndInvalidStrategyBudgetsCannotFallback() {
        for (var strategies : List.of(
                List.of(Map.<String, Object>of("code", "one", "processorCode", "first", "processorVersion", "2", "parameters", Map.of(), "quality", Map.of("minimumFieldCount", 1))),
                List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)), strategy("one", "first", Map.of("minimumFieldCount", 1))),
                java.util.stream.IntStream.range(0, 5).mapToObj(index -> strategy("s" + index, "first", Map.of("minimumFieldCount", 1))).toList())) {
            var fixture = new QualityStrategyFixture();
            fixture.delegate("first", context -> result("good", 801L));
            var context = fixture.context(11L, strategies);
            assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class);
            assertThat(fixture.calls).isEmpty();
        }
    }

    private static io.saasforge.fileparsing.core.workspace.FileParseIssue issue(Long id, FileParseProcessorContext context) {
        return new io.saasforge.fileparsing.core.workspace.FileParseIssue(id, context.tenantId(), context.sourceAppId(), context.requestId(),
                context.stageReceiptId(), 21L, null, 101L, "EXTRACTION_WARNING", io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity.WARNING,
                false, false, "verify the source", null, "SYSTEM", null, "file-parse-test:41", QualityStrategyFixture.NOW);
    }

    @Test
    void delegateGroupAndIssueScopeViolationsAreNotQualityRejections() {
        for (boolean wrongIssue : List.of(false, true)) {
            var fixture = new QualityStrategyFixture();
            fixture.delegate("first", context -> wrongIssue
                    ? new io.saasforge.fileparsing.core.stage.FileParseProcessorResult(
                            io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,
                            result("good", 801L).safePayload(), List.of(issue(91L, new FileParseProcessorContext(7L, 12L, 9L,
                            context.stageCode(), Map.of()))))
                    : io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(Map.of("extractedCandidateGroups",
                            List.of(Map.of("groupId", "99", "candidate", Map.of("fields", Map.of("value", "good")))))));
            fixture.delegate("second", context -> result("unexpected", 802L));
            var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                    strategy("two", "second", Map.of("minimumFieldCount", 1))));
            assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class);
            assertThat(fixture.calls).containsExactly("first");
        }
    }

    @Test
    void persistedDecisionCannotOverrideTheActualCandidateEvenWithAValidStoredDigest() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("", 801L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1))));
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(FileParseStageExecutionException.class);
        var child = fixture.units.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "root-1").getFirst();
        var altered = (tools.jackson.databind.node.ObjectNode) child.result();
        var decision = altered.putObject("_fileParseExtractionDecision");
        decision.put("accepted", true).put("strategyCode", "one"); decision.putArray("reasons");
        var replaced = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(child.unitId(), child.scope(), child.plan(), child.state(),
                child.generation(), child.attempt(), null, altered, io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(altered),
                child.createdArtifactIds(), null, false, child.parentAttempt(), null);
        fixture.units.values.put(child.scope() + ":" + child.plan().unitCode(), replaced);
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("decision");
        assertThat(fixture.calls).containsExactly("first");
    }

    @Test
    void blockingDelegateIssueStopsBeforeAnotherProviderAndRetainsOriginalEvidence() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> new io.saasforge.fileparsing.core.stage.FileParseProcessorResult(
                io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,
                result("", 801L).safePayload(), List.of(blockingIssue(context))).withCreatedArtifactIds(List.of(801L)));
        fixture.delegate("second", context -> result("must-not-be-sent", 802L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                strategy("two", "second", Map.of("minimumFieldCount", 1))));
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
            assertThat(failure).hasMessage("FILE_PARSE_EXTRACTION_BLOCKING_ISSUE");
            assertThat(failure.retryable()).isFalse();
        });
        assertThat(fixture.calls).containsExactly("first");
        assertThat(fixture.units.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "root-1")).singleElement().satisfies(child -> {
            assertThat(child.state()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED);
            assertThat(child.createdArtifactIds()).containsExactly(801L);
            assertThat(child.result().at("/_fileParseUnitIssues/0/issueCode").asText()).isEqualTo("SOURCE_ACCESS_DENIED");
            assertThat(child.result().at("/extractedCandidate/fields/value").asText()).isEmpty();
            assertThat(child.result().at("/_fileParseExtractionDecision/reasons").toString()).doesNotContain("SOURCE_ACCESS_DENIED");
        });
    }

    @Test
    void replayedSuccessfulAttemptWithBlockingIssueCannotAdvanceToAnotherProvider() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("must-not-replay", 801L));
        fixture.delegate("second", context -> result("must-not-be-sent", 802L));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                strategy("two", "second", Map.of("minimumFieldCount", 1))));
        var scope = new FileParseExecutionScope(7L, 11L, 9L);
        var root = fixture.units.findByRequest(scope).getFirst();
        var configured = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parse(root.plan().parameters(), fixture.mapper).getFirst();
        var plan = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.childPlan(root.plan(), configured, fixture.mapper);
        var retained = fixture.mapper.valueToTree(Map.of("extractedCandidate", Map.of("fields", Map.of()),
                "_fileParseExtractionDecision", Map.of("accepted", false, "reasons", List.of("MINIMUM_FIELD_COUNT"), "strategyCode", "one"),
                "_fileParseUnitIssues", List.of(blockingIssue(context))));
        var child = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(71L, scope, plan,
                io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED, 2L, 1, null, retained,
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(retained), List.of(801L), null, false, 1, null);
        fixture.units.values.put(scope + ":" + plan.unitCode(), child);
        assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
            assertThat(failure).hasMessage("FILE_PARSE_EXTRACTION_BLOCKING_ISSUE");
            assertThat(failure.retryable()).isFalse();
        });
        assertThat(fixture.calls).isEmpty();
        assertThat(fixture.units.findAttempts(scope, "root-1")).containsExactly(child);
    }

    private static io.saasforge.fileparsing.core.workspace.FileParseIssue blockingIssue(FileParseProcessorContext context) {
        return new io.saasforge.fileparsing.core.workspace.FileParseIssue(93L, context.tenantId(), context.sourceAppId(), context.requestId(),
                context.stageReceiptId(), 21L, null, 101L, "SOURCE_ACCESS_DENIED", io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity.BLOCKING,
                true, false, "source access denied", null, "SYSTEM", null, "file-parse-test:41", QualityStrategyFixture.NOW);
    }

    @Test
    void trustedRoutedRootMetadataSurvivesFullStrategyAndAttemptExecutionWithoutReachingDelegateParameters() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> {
            assertThat(context.safeParameters()).isEmpty();
            return result("", 801L);
        });
        fixture.delegate("second", context -> result("selected", 802L));
        var metadata = Map.of("routeCode", "configured-route", "profileContentHash", "a".repeat(64), "evidenceDigest", "b".repeat(64));
        var context = fixture.context(11L, List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)),
                strategy("two", "second", Map.of("minimumFieldCount", 1))), Map.of("_fileParseDecision", metadata));
        var result = fixture.strategy.execute(context);
        assertThat(result.createdArtifactIds()).containsExactly(801L, 802L);
        assertThat(fixture.calls).containsExactly("first", "second");
        var scope = new FileParseExecutionScope(7L, 11L, 9L);
        assertThat(fixture.units.findByRequest(scope).getFirst().plan().parameters()).containsEntry("_fileParseDecision", metadata);
        assertThat(fixture.units.findAttempts(scope, "root-1")).hasSize(2);
        assertThat(fixture.strategy.execute(context).createdArtifactIds()).containsExactly(801L, 802L);
        assertThat(fixture.calls).containsExactly("first", "second");
    }

    @Test
    void routedMetadataDoesNotRelaxUnknownBusinessParametersOrPublicProcessorSchema() {
        var fixture = new QualityStrategyFixture();
        fixture.delegate("first", context -> result("selected", 801L));
        var strategies = List.of(strategy("one", "first", Map.of("minimumFieldCount", 1)));
        for (var additional : List.<Map<String, Object>>of(Map.of("unknownBusinessParameter", true),
                Map.of("_fileParseDecision", "untyped"),
                Map.of("_fileParseDecision", Map.of("routeCode", "one", "profileContentHash", "a".repeat(64))),
                Map.of("_fileParseDecision", Map.of("routeCode", "one", "profileContentHash", "a".repeat(64), "evidenceDigest", "wrong")),
                Map.of("_fileParseDecision", Map.of("routeCode", "x".repeat(1025), "profileContentHash", "a".repeat(64), "evidenceDigest", "b".repeat(64))))) {
            var context = fixture.context(11L, strategies, additional);
            assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class);
        }
        var publicParameters = Map.<String, Object>of("strategies", strategies, "_fileParseDecision",
                Map.of("routeCode", "configured-route", "profileContentHash", "a".repeat(64), "evidenceDigest", "b".repeat(64)));
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parse(publicParameters, fixture.mapper))
                .isInstanceOf(IllegalArgumentException.class);
        var schemas = com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance());
        assertThat(schemas.getSchema(fixture.strategy.descriptor().safeParameterSchema()).validate(fixture.mapper.valueToTree(publicParameters))).isNotEmpty();
        assertThat(fixture.calls).isEmpty();
    }

    @Test
    void refusesRecursiveDelegateAndVersionDriftBeforeCallingAnyDelegate() {
        for (String forbidden : List.of("document.strategy-extract", "document.routed-extract", "document.extraction-attempt", "unregistered-version")) {
            var fixture = new QualityStrategyFixture();
            var context = fixture.context(11L, List.of(strategy("one", forbidden, Map.of("minimumFieldCount", 1))));
            assertThatThrownBy(() -> fixture.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class);
            assertThat(fixture.calls).isEmpty();
        }
    }
}
