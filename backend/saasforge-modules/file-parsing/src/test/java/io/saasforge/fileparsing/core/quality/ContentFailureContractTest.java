package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence;
import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence.ArtifactReference;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailureException;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class ContentFailureContractTest {
    private static final String SHA = "a".repeat(64);
    private static final String CODE = "FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING";
    private static final FileParseExecutionScope SCOPE = new FileParseExecutionScope(7L, 11L, 301L);
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void failureWriteKeepsMandatoryTypedContractAndDiagnosticOverload() throws Exception {
        var methods = java.util.Arrays.stream(FileParseExecutionUnitRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("fail")).toList();
        assertThat(methods).hasSize(2);
        var mandatory = FileParseExecutionUnitRepository.class.getDeclaredMethod("fail",
                FileParseUnitSnapshot.class, FileParseUnitFailure.class, Instant.class);
        assertThat(java.lang.reflect.Modifier.isAbstract(mandatory.getModifiers())).isTrue();
        var diagnostics = FileParseExecutionUnitRepository.class.getDeclaredMethod("fail",
                FileParseUnitSnapshot.class, FileParseUnitFailure.class, List.class, Instant.class);
        assertThat(diagnostics.isDefault()).isTrue();
    }

    @Test
    void defaultDiagnosticOverloadDelegatesOnlyEmptyEvidenceAndRejectsUnsupportedAssociation() {
        var repository = mock(FileParseExecutionUnitRepository.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        var lease = child();
        var failure = FileParseUnitFailure.content(CODE, facts(List.of(problem())), mapper);
        var now = Instant.parse("2026-10-27T00:00:00Z");
        when(repository.fail(lease, failure, now)).thenReturn(true);
        assertThat(repository.fail(lease, failure, List.of(), now)).isTrue();
        assertThatThrownBy(() -> repository.fail(lease, failure, List.of(201L), now))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("diagnostic failure association unavailable");
        verify(repository, org.mockito.Mockito.times(1)).fail(lease, failure, now);
    }

    @Test
    void capabilitiesAreExplicitImmutableAndExtractionOnly() {
        var ordinary = FileParseProcessorDescriptor.builder("extract", "1", FileParseStageCode.EXTRACT).build();
        assertThat(ordinary.contentFailureReasons()).isEmpty();
        var declared = FileParseProcessorDescriptor.builder("extract", "1", FileParseStageCode.EXTRACT)
                .contentFailures(Set.of(FileParseContentFailureReason.FIELD_MISSING)).build();
        assertThat(declared.contentFailureReasons()).containsExactly(FileParseContentFailureReason.FIELD_MISSING);
        assertThatThrownBy(() -> declared.contentFailureReasons().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> FileParseProcessorDescriptor.builder("clean", "1", FileParseStageCode.CLEAN)
                .contentFailures(Set.of(FileParseContentFailureReason.FIELD_MISSING)).build()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exceptionRetainsAllTypedReasonsButNoArbitraryErrorMessageOrIdentity() {
        var problems = List.of(problem(), new FileParseContentProblem(FileParseContentFailureReason.AMBIGUOUS_LAYOUT,
                "AMBIGUOUS_ANCHOR", "/reference"));
        var failure = new FileParseContentFailureException(CODE, problems, List.of(101L), List.of(201L));
        assertThat(failure.retryable()).isFalse();
        assertThat(failure.getMessage()).isEqualTo(CODE);
        assertThat(failure.reasons()).containsExactlyInAnyOrder(FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT);
        assertThatThrownBy(() -> failure.problems().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new FileParseContentFailureException("unsafe URL or credential", problems, List.of(101L), List.of(201L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "MISSING", "/bad~3"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bindsActualLeaseAndPlansAndSurvivesJsonRoundTrip() {
        var facts = facts(List.of(problem()));
        var failure = FileParseUnitFailure.content(CODE, facts, mapper);
        failure.verifyDigest(mapper);
        facts.requireFor(child(), mapper);
        var restored = mapper.readValue(mapper.writeValueAsString(failure), FileParseUnitFailure.class);
        restored.verifyDigest(mapper);
        assertThat(restored).isEqualTo(failure);
        assertThat(facts.child().parentAttempt()).isEqualTo(3);
        assertThat(facts.binding().scope().sourceAppId()).isEqualTo(11L);
        assertThatThrownBy(() -> facts.problems().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(FileParseUnitFailure.standard("OCR_TIMEOUT", true).evidence()).isNull();
    }

    @Test
    void rejectsWrongDigestWrongAppAndMissingOrReorderedSources() {
        var facts = facts(List.of(problem()));
        assertThatThrownBy(() -> new FileParseUnitFailure(CODE, false, facts, "f".repeat(64)).verifyDigest(mapper))
                .isInstanceOf(IllegalArgumentException.class);
        var other = child();
        var wrong = new FileParseUnitSnapshot(other.unitId(), new FileParseExecutionScope(7L, 12L, 301L), other.plan(),
                other.state(), other.generation(), other.attempt(), other.leaseUntil(), null, null, List.of(), null, true, 3, null);
        assertThatThrownBy(() -> facts.requireFor(wrong, mapper)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseContentFailureEvidence.capture(root(), child(), List.of(problem()), List.of(),
                List.of(new ArtifactReference(201L, FileParseArtifactRole.OCR_RAW, SHA)), List.of(101L), mapper)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsOversizedFactsAndRetryableOrSuccessfulContentFailure() {
        var problems = new ArrayList<FileParseContentProblem>();
        for (int i = 0; i < 128; i++) problems.add(new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING,
                "REQUIRED_FIELD_MISSING", "/" + "x".repeat(1000) + i));
        assertThatThrownBy(() -> facts(problems)).isInstanceOf(IllegalArgumentException.class);
        var failure = FileParseUnitFailure.content(CODE, facts(List.of(problem())), mapper);
        assertThatThrownBy(() -> new FileParseUnitFailure(CODE, true, failure.evidence(), failure.digest()))
                .isInstanceOf(IllegalArgumentException.class);
        var child = child();
        assertThatThrownBy(() -> new FileParseUnitSnapshot(child.unitId(), SCOPE, child.plan(), FileParseUnitSnapshot.State.SUCCEEDED,
                5, 2, null, mapper.createObjectNode(), SHA, List.of(), null, false, 3, failure)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyPersistedBoundFailureCanEscapeAsAContentSwitchSignal() {
        for (int mode : List.of(0, 1, 2)) {
            var failure = FileParseUnitFailure.content(CODE, facts(List.of(problem())), mapper);
            var bound = new FileParseUnitFailureException(failure);
            var repository = mock(FileParseExecutionUnitRepository.class);
            var child = child();
            when(repository.freezeBatch(eq(SCOPE), any(), eq(5L), any())).thenReturn(List.of(child));
            when(repository.claim(eq(SCOPE), eq(child.plan().unitCode()), eq(5L), any(), any())).thenReturn(Optional.of(child));
            when(repository.fail(any(), any(), eq(List.<Long>of()), any())).thenAnswer(call -> {
                if (mode == 2) throw new IllegalStateException("fixture database unavailable");
                return mode == 1;
            });
            var request = mock(FileParseRequestSnapshot.class);
            when(request.versionNo()).thenReturn(5L);
            var workspace = mock(FileParseStageWorkspaceView.class);
            when(workspace.request()).thenReturn(request);
            var context = new FileParseProcessorContext(7L, 11L, 301L, FileParseStageCode.EXTRACT,
                    Map.of(), Map.of(), workspace, null, 701L);
            var service = new FileParseUnitExecutionService(repository, (plan, input) -> { throw bound; },
                    mapper, Clock.fixed(Instant.parse("2026-10-27T00:00:00Z"), ZoneOffset.UTC));
            var assertion = assertThatThrownBy(() -> service.execute(context, List.of(child.plan())));
            if (mode == 1) assertion.isSameAs(bound);
            else assertion.hasMessage("FILE_PARSE_CONTENT_FAILURE_NOT_RECORDED").isNotInstanceOf(FileParseUnitFailureException.class);
            verify(repository).fail(eq(child), eq(failure), eq(List.<Long>of()), any());
        }
    }

    private FileParseContentFailureEvidence facts(List<FileParseContentProblem> problems) {
        return FileParseContentFailureEvidence.capture(root(), child(), problems,
                List.of(new ArtifactReference(101L, FileParseArtifactRole.PREPROCESS_PAGE, SHA)),
                List.of(new ArtifactReference(201L, FileParseArtifactRole.OCR_RAW, SHA)), List.of(101L), mapper);
    }
    private static FileParseContentProblem problem() {
        return new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/reference");
    }
    private static FileParseUnitSnapshot root() {
        var plan = new FileParseUnitPlan("root", 401L, List.of(101L), 501L, "handler", "document.strategy-extract", "1",
                Map.of(), SHA, null, FileParseUnitKind.ROOT, null);
        return new FileParseUnitSnapshot(601L, SCOPE, plan, FileParseUnitSnapshot.State.RUNNING, 5, 3,
                Instant.parse("2026-10-27T01:00:00Z"), null, null, List.of(), null, true, null, null);
    }
    private static FileParseUnitSnapshot child() {
        var plan = new FileParseUnitPlan("attempt", 401L, List.of(101L), 501L, "handler", "document.extraction-attempt", "1",
                Map.of(), SHA, "root", FileParseUnitKind.STRATEGY, null);
        return new FileParseUnitSnapshot(602L, SCOPE, plan, FileParseUnitSnapshot.State.RUNNING, 5, 2,
                Instant.parse("2026-10-27T01:00:00Z"), null, null, List.of(), null, true, 3, null);
    }
}
