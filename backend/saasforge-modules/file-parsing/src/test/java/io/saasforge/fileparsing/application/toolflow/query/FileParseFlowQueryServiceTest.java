package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowOwnerQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseFlowQueryServiceTest {
    final FileParseFlowRunRepository runs = mock(FileParseFlowRunRepository.class);
    final FileParseFlowReadRepository repository = mock(FileParseFlowReadRepository.class);
    final FileParseFlowReadAccess access = mock(FileParseFlowReadAccess.class);
    final FileParseFlowQueryService service = new FileParseFlowQueryService(runs, repository, access);
    final FlowOwnerQuery owner = FlowOwnerQuery.production(100L, 200L);
    final FlowPageQuery page = new FlowPageQuery(1, 20);
    final FileParseFlowRunRef reference = new FileParseFlowRunRef(new FileParseFlowScope(7L, 1L), 200L);
    final FlowRunSnapshot run = mock(FlowRunSnapshot.class);
    SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(7L, "tenant", "PLATFORM", "Tenant", 1L),
                new AppContext(app, "app-" + app, "App", 0L), Set.of(7L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Test", "INTERNAL"), Set.of(), Set.of(), List.of(), null,
                Set.of(), Set.of(), "flow-query-test", AuthenticationMethod.BEARER, 901L);
    }
    @BeforeEach void source() {
        when(run.id()).thenReturn(200L);
        when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(reference.scope(), 100L, FileParseStageCode.EXTRACT));
        when(runs.find(reference)).thenReturn(Optional.of(run));
    }
    @Test void exactOwnerAndAppAreRequiredBeforeAnyListOrBodyRead() {
        for (var unrelated : List.of(FlowOwnerQuery.production(101L, 200L), FlowOwnerQuery.debug(700L, 710L, 200L))) {
            assertThatThrownBy(() -> service.pageNodes(context(1), unrelated, page)).hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
        }
        assertThatThrownBy(() -> service.pageNodes(context(2), owner, page)).hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
        verifyNoInteractions(repository, access);
        verify(runs).find(new FileParseFlowRunRef(new FileParseFlowScope(7L, 2L), 200L));
    }
    @Test void safeListingDoesNotReadAnyPayloadAndRevokedBodyAccessStopsBeforeItsQuery() {
        when(repository.pageNodes(reference, FlowNodeFilter.all(), page)).thenReturn(new FlowPage<>(List.of(), 0, 1, 20));
        assertThat(service.pageNodes(context(1), owner, page).items()).isEmpty();
        verify(access).production(any(), org.mockito.ArgumentMatchers.eq(100L), org.mockito.ArgumentMatchers.eq(false));
        when(repository.nodeExists(reference, 201L)).thenReturn(true);
        doThrow(new SecurityException("fixture source access revoked")).when(access).output(any(), any(), any());
        assertThatThrownBy(() -> service.readOutput(context(1), owner, 201L)).hasMessage("FILE_PARSE_FLOW_FORBIDDEN");
        verify(repository, never()).output(any(), any());
    }
    @Test void decisionEvidenceRequiresTheActualNodeAndCurrentBodyAccessBeforeSelectingItsJson() {
        when(repository.nodeExists(reference, 201L)).thenReturn(true);
        when(repository.decisionNodeId(reference, 301L)).thenReturn(Optional.of(201L));
        doThrow(new SecurityException("revoked")).when(access).output(any(), any(), any());
        assertThatThrownBy(() -> service.readDecisionEvidence(context(1), owner, 301L)).hasMessage("FILE_PARSE_FLOW_FORBIDDEN");
        verify(repository, never()).decisionEvidence(any(), any(), any());
        assertThatThrownBy(() -> service.readDecisionEvidence(context(1), owner, 302L)).hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
    }
    @Test void aMissingExactPlanResolverNeverSubstitutesTheLatestProfile() {
        assertThatThrownBy(() -> service.structure(context(1), owner)).hasMessage("FILE_PARSE_FLOW_PLAN_UNAVAILABLE");
        verifyNoInteractions(repository);
    }
    @Test void exactFrozenStructureContainsNoConstantOrParameterBodies() {
        var definition = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"root","steps":[
                  {"type":"FOREACH","id":"pages","items":{"type":"CONSTANT","value":[]},"parallelism":2,"failurePolicy":"REQUIRE_ALL",
                   "body":{"type":"TOOL","id":"read","tool":{"code":"test.read","version":"1"},"inputs":{},"parameters":{"private":"do-not-project"},"retry":{"maxAttempts":1}}}
                ],"yield":{"type":"CONSTANT","value":"do-not-project"}}}
                """);
        var plan = mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);
        when(plan.definition()).thenReturn(definition);
        when(plan.digest()).thenReturn("a".repeat(64));
        when(run.planDigest()).thenReturn("a".repeat(64));
        var detailed = new FileParseFlowQueryService(runs, repository, access, () -> value ->
                new io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.Resolved(plan, false, false));
        var structure = detailed.structure(context(1), owner);
        assertThat(structure.nodes()).hasSize(3);
        assertThat(structure.nodes().getLast().nodePath()).isEqualTo("body/steps/pages/body");
        assertThat(structure.nodes().getLast().parentPath()).isEqualTo("body/steps/pages");
        assertThat(io.saasforge.common.json.JsonContractSupport.strictMapper().writeValueAsString(structure))
                .doesNotContain("do-not-project", "parameters", "inputs", "value", "target");
        when(run.planDigest()).thenReturn("b".repeat(64));
        assertThatThrownBy(() -> detailed.structure(context(1), owner)).hasMessage("FILE_PARSE_FLOW_PLAN_DRIFT");
    }
    @Test void parentNodeOrAttemptCannotEscapeTheCurrentFlow() {
        when(repository.nodeExists(reference, 999L)).thenReturn(false);
        assertThatThrownBy(() -> service.pageAttempts(context(1), owner, 999L, page)).hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
        verify(repository, never()).pageAttempts(any(), any(), any());
        assertThatThrownBy(() -> service.pageNodes(context(1), owner, new FlowNodeFilter(999L, false, null, null, null), page))
                .hasMessage("FILE_PARSE_FLOW_NOT_FOUND");
        verify(repository, never()).pageNodes(any(), any(), any());
    }
}
