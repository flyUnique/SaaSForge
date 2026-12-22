package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/** Real persisted Run, Revision, native File bindings and pins; dependency drift is an exact validator seam. */
class FileParseDebugHistoricalReadPostgresTest extends FileParseDebugRunPostgresSupport {
    private static final String DRIFT = "supplied frozen flow differs from server dependencies";

    @AfterEach void restoreCurrentAdmissionValidator() {
        reset(definitionValidator);
        when(definitionValidator.freezeImplementations(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test void aRetiredDraftImplementationDoesNotBlockHistoryOrImmutableResultReads() {
        try (var fixture = fixture(false)) {
            var command = draftCommand(fixture, "historical-draft");
            var run = service().submit(context(10,7), command);
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            byte[] output = service().read(context(10,7),run.runId(),item.runCaseId(),false);
            byte[] diff = service().read(context(10,7),run.runId(),item.runCaseId(),true);
            var before = facts(run);
            var current = debug.findRun(run.scope(),run.runId()).orElseThrow();
            doThrow(new IllegalArgumentException(DRIFT)).when(definitionValidator).validate(argThat(value -> value.profileCode().equals("historical-draft")));

            assertThat(service().page(context(10,7),0,100)).extracting(FileParseDebugRecords.Run::runId).contains(run.runId());
            assertThat(service().query(context(10,7),run.runId())).isEqualTo(current);
            assertThat(service().cases(context(10,7),run.runId())).containsExactly(item);
            assertThat(service().read(context(10,7),run.runId(),item.runCaseId(),false)).containsExactly(output);
            assertThat(service().read(context(10,7),run.runId(),item.runCaseId(),true)).containsExactly(diff);
            var access = diagnosticAccess();
            var authorized = access.authorize(context(10,7),run.runId(),item.runCaseId());
            assertThat(access.output(context(10,7),authorized)).containsExactly(output);
            for (var file : authorized.technicalFiles()) assertThat(access.raw(context(10,7),authorized,file)).isNotEmpty();
            assertThat(diagnostics(access).debugSource(context(10,7),run.runId(),item.runCaseId(),101L).bytes()).isNotEmpty();
            assertThat(facts(run)).isEqualTo(before);
            assertThat(fixture.count()).hasValue(2);
        }
    }

    @Test void retiredSourceProfileImplementationKeepsRunAndRevisionExpectedReadable() {
        try (var fixture = fixture(false)) {
            var run = service().submit(context(10,7),command(fixture,"historical-source"));
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            var revision = debug.findRevision(run.scope(),item.revisionId()).orElseThrow();
            var expected = cases.readExpected(context(10,7),revision.revisionId());
            var output = service().read(context(10,7),run.runId(),item.runCaseId(),false);
            var before = facts(run);
            doThrow(new IllegalArgumentException(DRIFT)).when(definitionValidator).validate(any());

            assertThat(service().query(context(10,7),run.runId()).runId()).isEqualTo(run.runId());
            assertThat(service().read(context(10,7),run.runId(),item.runCaseId(),false)).containsExactly(output);
            assertThat(cases.page(context(10,7),0,100)).extracting(FileParseDebugRecords.CaseRecord::caseId).contains(revision.caseId());
            assertThat(cases.revisions(context(10,7),revision.caseId())).contains(revision);
            assertThat(cases.readExpected(context(10,7),revision.revisionId())).isEqualTo(expected);
            var owner=cases.get(context(10,7),revision.caseId());
            assertThatThrownBy(() -> cases.update(context(10,7),owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Update(
                    owner.versionNo(),owner.code(),"Changed",owner.tags()))).hasMessage(DRIFT);
            assertThat(cases.get(context(10,7),owner.caseId())).isEqualTo(owner);
            var authority = new io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization(
                    (scope, requester) -> context(scope.sourceAppId(),scope.tenantId()), requests,
                    () -> new io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)), () -> targets);
            var flow = new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowCurrentReadAccess(
                    org.mockito.Mockito.mock(io.saasforge.fileparsing.application.query.FileParseQueryApplicationService.class),
                    artifacts,caseSource,debug,outputService(),authority,debugFiles);
            flow.debug(context(10,7),run.runId(),item.runCaseId(),false);
            flow.debug(context(10,7),run.runId(),item.runCaseId(),true);
            assertThatThrownBy(() -> service().submit(context(10,7),command(fixture,"new-published-after-upgrade"))).hasMessage(DRIFT);
            assertThat(facts(run)).isEqualTo(before);
        }
    }

    @Test void historyReadCannotMakeTheRetiredDraftExecutableOrAdmissibleAgain() {
        try (var fixture = fixture(false)) {
            var command = draftCommand(fixture,"historical-draft");
            var prepared = service().prepare(context(10,7),new FileParseDebugRunCommands.Submit("before-upgrade",command.mode(),command.cases()));
            var run = service().submit(context(10,7),command);
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            var material = outputService().material(debug.findRun(run.scope(),run.runId()).orElseThrow(),item.runCaseId());
            var before = facts(run);
            doThrow(new IllegalArgumentException(DRIFT)).when(definitionValidator).validate(argThat(value -> value.profileCode().equals("historical-draft")));

            assertThatThrownBy(() -> caseSource.revalidateExecution(run.scope(),9L,"async-job:current",material.source(),material.targets())).hasMessage(DRIFT);
            assertThatThrownBy(() -> service().resume(context(10,7),run.runId(),new FileParseDebugRunCommands.Resume("old-resume"))).hasMessage(DRIFT);
            assertThatThrownBy(() -> service().submit(context(10,7),new FileParseDebugRunCommands.Submit("new-submit",command.mode(),command.cases()))).hasMessage(DRIFT);
            assertThatThrownBy(() -> service().submit(context(10,7),prepared)).hasMessage(DRIFT);
            assertThat(debug.findByIdempotencyKey(run.scope(),"old-resume")).isEmpty();
            assertThat(debug.findByIdempotencyKey(run.scope(),"new-submit")).isEmpty();
            assertThat(debug.findByIdempotencyKey(run.scope(),"before-upgrade")).isEmpty();
            assertThat(facts(run)).isEqualTo(before);
            assertThat(fixture.count()).hasValue(2);
        }
    }

    @Test void currentScopeAuthorAuthorityAndProfileStatusStillProtectHistoricalRuns() {
        try (var fixture = fixture(false)) {
            var run = service().submit(context(10,7),draftCommand(fixture,"historical-draft"));
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            assertThat(service().metadataSnapshot(context(10,7),run.runId()).cases()).hasSize(1);
            assertThatThrownBy(() -> service().metadataSnapshot(context(20,7),run.runId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service().metadataSnapshot(context(10,8),run.runId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service().query(context(20,7),run.runId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service().read(context(10,8),run.runId(),item.runCaseId(),false)).isInstanceOf(RuntimeException.class);
            var current = context(10,7);
            var otherAuthor = new io.saasforge.security.SecurityContext(current.tenantContext(),current.appContext(),
                    new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,11L,"Other","INTERNAL"),
                    current.roleCodes(),current.permissionCodes(),current.dataScopes(),current.traceId()).withSessionId(91L);
            assertThatThrownBy(() -> service().query(otherAuthor,run.runId())).hasMessageContaining("TARGET");
            assertThatThrownBy(() -> service().metadataSnapshot(otherAuthor,run.runId())).hasMessageContaining("TARGET");
            doThrow(new SecurityException("READ_SENSITIVE revoked")).when(handler).requireAccess(any(),any(),any());
            assertThatThrownBy(() -> service().read(current,run.runId(),item.runCaseId(),false)).isInstanceOf(SecurityException.class);
            assertThat(service().page(current,0,100)).isEmpty();
            reset(handler); when(handler.handlerCode()).thenReturn("handler");
            jdbc.update("update file_parse_profile set status='DISABLED' where profile_code='historical-draft'");
            assertThatThrownBy(() -> service().query(current,run.runId())).hasMessageContaining("TARGET");
            assertThatThrownBy(() -> service().metadataSnapshot(current,run.runId())).hasMessageContaining("TARGET");
        }
    }

    @Test void unchangedHistoryStillRequiresItsRealFileBindingAndFrozenDigest() {
        try (var fixture = fixture(false)) {
            var run = service().submit(context(10,7),command(fixture,"historical-guards"));
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            var access = diagnosticAccess();
            var read = access.authorize(context(10,7),run.runId(),item.runCaseId());
            var rawFile = read.technicalFiles().getFirst();
            assertThat(service().metadataSnapshot(context(10,7),run.runId()).cases()).hasSize(1);
            var original = new java.util.HashMap<>(objects);
            objects.clear();
            assertThatThrownBy(() -> access.raw(context(10,7),read,rawFile)).isInstanceOf(RuntimeException.class);
            objects.putAll(original);
            tx.executeWithoutResult(status -> debug.releasePins(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId(),9L,null,NOW));
            assertThatThrownBy(() -> access.authorize(context(10,7),run.runId(),item.runCaseId())).hasMessage("DEBUG_DIAGNOSTIC_SOURCE_INVALID");
            jdbc.update("update file_binding set unbound_at=?,unbound_by_type='SYS_USER',unbound_by_id=9 where file_id in (select id from file_asset where file_code='image')",java.sql.Timestamp.from(NOW));
            assertThatThrownBy(() -> service().query(context(10,7),run.runId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service().metadataSnapshot(context(10,7),run.runId())).isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_debug_run set frozen_digest=? where id=?","f".repeat(64),run.runId());
            var corrupted = debug.findRun(run.scope(),run.runId()).orElseThrow();
            assertThatThrownBy(() -> outputService().material(corrupted,item.runCaseId())).hasMessageContaining("DEBUG_OUTPUT_UNAVAILABLE");
        }
    }

    private FileParseDebugDiagnosticAccess diagnosticAccess() {
        return new FileParseDebugDiagnosticAccess(debug,outputService(),caseSource,debugFiles,files -> {
            assertThat(files).as("this fixture only contains ordinary technical files").isEmpty();
        });
    }
    private FileParseDiagnosticQueryService diagnostics(FileParseDebugDiagnosticAccess access) {
        return new FileParseDiagnosticQueryService(caseSource,artifacts,relations,units,preprocess,receipts,access,JSON);
    }
    private Object facts(FileParseDebugRecords.Run run) {
        return List.of(debug.findRun(run.scope(),run.runId()).orElseThrow(),debug.pageRunCases(run.scope(),run.runId(),0,100),
                debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId()),
                jdbc.queryForList("select id,source_selection,source_digest,expected_file_code,expected_digest from file_parse_debug_case_revision order by id"),formalFacts());
    }
    private FileParseDebugRunCommands.Submit draftCommand(Fixture fixture,String code) {
        var base = targets.published(context(10,7),31L).definition();
        var definition = new FileParseProfileDefinition(10L,code,"Historical draft",1,"handler",base.inputPolicy(),base.stages(),base.outputSchema(),
                base.qualityPolicy(),base.reviewPolicy(),base.retentionPolicy());
        var version = new FileParseProfileVersion(511L,510L,10L,code,1,"handler",FileParseProfileVersion.Status.DRAFT,
                definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),
                CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(status -> profiles().insertDraftProfile(new FileParseProfile(510L,10L,code,"Historical draft","handler",null,
                FileParseProfile.Status.DRAFT),version,9L,NOW));
        var selection = command(fixture,code).cases().getFirst();
        var choices = selection.targets().stream().map(value -> value.side() == io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE
                ? new FileParseDebugPlanFactory.TargetChoice(value.side(),FileParseDebugTarget.Kind.DRAFT_SNAPSHOT,511L,0,version.contentHash(),List.of()) : value).toList();
        return new FileParseDebugRunCommands.Submit(code,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of(new FileParseDebugRunCommands.CaseSelection(selection.revisionId(),choices)));
    }
}
