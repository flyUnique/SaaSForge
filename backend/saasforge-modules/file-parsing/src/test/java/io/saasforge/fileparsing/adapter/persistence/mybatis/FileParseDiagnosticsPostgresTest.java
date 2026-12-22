package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticViews;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDiagnosticsPostgresTest extends FileParseDebugRunPostgresSupport {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void retainedProductionDiagnosticsSurviveImplementationChangesWithoutBecomingExecutable(boolean failed) {
        normalSource=true; normalLayout=true; normalCrop=!failed; normalFailure=failed; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(failed
                ? Map.of("target","/value","anchor",Map.of("text","Absent"),"required",true)
                : Map.of("target","/width","anchor",Map.of("text","Width 2"),"direction","SELF"))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        try(var fixture=fixture(false)) {
            var evidence=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE
                    && "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).findFirst().orElseThrow();
            var before=diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first());
            var history=diagnostics().failureHistory(context(10,7),100L,"root",0,100);
            var timeline=diagnostics().productionTimeline(context(10,7),100L,null);
            var formal=formalFacts(); int calls=fixture.count().get();
            org.mockito.Mockito.doThrow(new IllegalArgumentException("supplied frozen flow differs from server dependencies"))
                    .when(definitionValidator).validate(org.mockito.ArgumentMatchers.any());
            try {
                assertThat(diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(before.entries());
                assertThat(diagnostics().failureHistory(context(10,7),100L,"root",0,100)).isEqualTo(history);
                assertThat(diagnostics().productionTimeline(context(10,7),100L,null)).isEqualTo(timeline);
                assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.RULE_REPLAY))
                        .hasMessage("supplied frozen flow differs from server dependencies");
                assertThatThrownBy(() -> diagnostics().production(context(20,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> diagnostics().production(context(10,8),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
                org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
                assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(SecurityException.class);
                assertThat(fixture.count()).hasValue(calls); assertThat(formalFacts()).isEqualTo(formal);
            } finally {
                org.mockito.Mockito.reset(definitionValidator);
                org.mockito.Mockito.when(definitionValidator.freezeImplementations(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> call.getArgument(0));
            }
        }
    }

    @Test void wholeTimelineAuthorizesAllThreeActualProfilesAndRejectsThirdHandlerOrApp() {
        addTimelineProfile(41L,"second","handler");
        addTimelineProfile(51L,"third","handler");
        var timeline=diagnostics().productionTimeline(context(10,7),100L,null);
        assertThat(timeline).filteredOn(value -> value.kind().equals("ROOT")).hasSize(3);
        assertThatThrownBy(() -> diagnostics().productionTimeline(context(20,7),100L,null)).isInstanceOf(RuntimeException.class);
        addTimelineProfile(61L,"fourth","other-handler");
        org.mockito.Mockito.doThrow(new SecurityException("third handler denied")).when(otherHandler).requireAccess(
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> diagnostics().productionTimeline(context(10,7),100L,null)).hasMessage("third handler denied");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_run",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_invocation",Integer.class)).isZero();
    }
    private void addTimelineProfile(long id,String code,String handlerCode) {
        var original=profiles.findVersionById(10L,31L).orElseThrow();
        var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,code,code,1,handlerCode,
                original.inputPolicy(),original.stageConfig(),original.outputSchema(),original.qualityPolicy(),original.reviewPolicy(),original.retentionPolicy());
        var version=new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(id,id-1,10L,code,1,handlerCode,
                io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED,original.inputPolicy(),original.stageConfig(),original.outputSchema(),original.qualityPolicy(),original.reviewPolicy(),original.retentionPolicy(),
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
        tx.executeWithoutResult(status -> {
            profiles.savePublishedSnapshot(new io.saasforge.fileparsing.core.profile.FileParseProfile(null,10L,code,code,handlerCode,null,
                    io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),version,
                    io.saasforge.fileparsing.port.FileParseProfilePublication.system(10L,"test-profile"),NOW);
            groups.save(new io.saasforge.fileparsing.core.workspace.FileParseGroup(id+1000,7L,10L,100L,code,"DOCUMENT",0,
                    io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED,null,Map.of(),0,"SYS_USER",8L,null,NOW,"SYS_USER",8L,null,NOW));
            groups.replaceGroupItems(7L,10L,100L,id+1000,List.of(new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(id+2000,7L,10L,100L,id+1000,101L,0,
                    io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,NOW)));
            units.freeze(SCOPE,new io.saasforge.fileparsing.core.flow.FileParseUnitPlan(code,id+1000,rootPlan.artifactIds(),id,handlerCode,
                    rootPlan.processorCode(),rootPlan.processorVersion(),rootPlan.parameters(),rootPlan.inputDigest(),null,
                    io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null),1,NOW);
        });
    }
    @org.junit.jupiter.api.BeforeEach void clearFailedDiagnostics() { jdbc.execute("truncate file_parse_failed_diagnostic_evidence"); }
    FileParseDiagnosticQueryService diagnostics() {
        return new FileParseDiagnosticQueryService(caseSource, artifacts, relations, units, preprocess, receipts,
                new FileParseDebugDiagnosticAccess(debug, outputService(), caseSource, debugFiles, values -> { throw new AssertionError("ordinary diagnostics cannot invent native Flow Files"); }), JSON);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"CANCELLED","GENERATION","EXPIRED"})
    void realPublicationCannotAssociateAfterCancellationGenerationOrLeaseChanges(String race) {
        missingRootSource();
        var published=new java.util.concurrent.atomic.AtomicReference<List<Long>>();
        normalFailureBeforeConverge=failure -> {
            published.set(failure.diagnosticArtifactIds());
            assertThat(published.get()).isNotEmpty();
            if(race.equals("CANCELLED")) jdbc.update("update file_parse_request set status='CANCELLED' where id=100 and tenant_id=7 and source_app_id=10");
            else if(race.equals("GENERATION")) jdbc.update("update file_parse_request set version_no=version_no+1 where id=100 and tenant_id=7 and source_app_id=10");
            else if(race.equals("RECEIPT_GENERATION")) jdbc.update("update file_parse_stage_receipt set request_generation=request_generation+1 where id=401");
            else if(race.equals("RECEIPT_JOB")) jdbc.update("update file_parse_stage_receipt set async_job_id=999 where id=401");
            else jdbc.update("update file_parse_execution_unit set lease_until=? where id=?",java.sql.Timestamp.from(NOW.minusSeconds(1)),normalFailureLease.unitId());
        };
        try(var fixture=fixture(false)) {
            assertThat(units.failedDiagnostics(SCOPE,"root",0,100)).isEmpty();
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,published.get().getFirst(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            assertThat(fixture.count()).hasValue(1);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"RECEIPT_GENERATION","RECEIPT_JOB"})
    void mismatchedReceiptGenerationOrJobCannotOwnFailureEvidence(String fact) {
        realPublicationCannotAssociateAfterCancellationGenerationOrLeaseChanges(fact);
    }
    private void missingRootSource() {
        normalSource=true; normalLayout=true; normalFailure=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Absent"),"required",true))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
    }
    @Test void invalidDiagnosticOwnerRollsBackFailureAndRetentionRemovesScopedAssociationsAndEdges() {
        missingRootSource();
        try(var fixture=fixture(false)) {
            var fact=units.failedDiagnostics(SCOPE,"root",0,100).getFirst();
            var plan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("other",rootPlan.groupId(),rootPlan.artifactIds(),rootPlan.profileVersionId(),rootPlan.businessHandlerCode(),rootPlan.processorCode(),rootPlan.processorVersion(),rootPlan.parameters(),rootPlan.inputDigest(),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
            var lease=tx.execute(status -> { units.freeze(SCOPE,plan,1,NOW); return units.claim(SCOPE,"other",1,NOW,NOW.plusSeconds(60)).orElseThrow(); });
            assertThatThrownBy(() -> tx.execute(status -> units.fail(lease,io.saasforge.fileparsing.core.flow.FileParseUnitFailure.standard(fact.errorCode(),false),List.of(fact.evidenceArtifactId()),NOW)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(units.findByUnitCode(SCOPE,"other").orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.RUNNING);
            assertThat(units.failedDiagnostics(SCOPE,"root",0,100)).containsExactly(fact);
            assertThat(diagnostics().failureHistory(context(10,7),100L,"root",0,1).entries()).containsExactly(fact);
            assertThat(diagnostics().failureHistory(context(10,7),100L,"root",fact.id(),1).entries()).isEmpty();
            assertThat(units.failedDiagnostics(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(8L,10L,100L),"root",0,100)).isEmpty();
            jdbc.update("update file_parse_request set status='FAILED',terminal_at=? where id=100",java.sql.Timestamp.from(NOW.minusSeconds(365L*86400)));
            assertThat(receiptMapper.findArtifactRetentionCandidates(7L,10L,NOW,null,null,100)).isEmpty(); // Actual revision/run pins.
            jdbc.update("update file_parse_debug_source_pin set unbound_at=?,unbound_by_type='SYSTEM',unbound_execution_ref='async-job:801' where source_request_id=100",java.sql.Timestamp.from(NOW)); // Arrange expired/released pin facts for native cleanup SQL.
            assertThat(receiptMapper.findArtifactRetentionCandidates(7L,10L,NOW,null,null,100)).extracting(value -> value.requestId()).contains(100L);
            tx.executeWithoutResult(status -> {
                assertThat(receiptMapper.lockArtifactRetentionRequests(7L,20L,NOW,List.of(100L))).isEmpty();
                assertThat(receiptMapper.clearFailedDiagnosticRefs(7L,20L,List.of(100L))).isZero();
                assertThat(receiptMapper.lockArtifactRetentionRequests(7L,10L,NOW,List.of(100L))).containsExactly(100L);
                assertThat(receiptMapper.clearFailedDiagnosticRefs(7L,10L,List.of(100L))).isEqualTo(1);
                assertThat(receiptMapper.clearDiagnosticRelations(7L,10L,List.of(100L))).isPositive();
                assertThat(receiptMapper.clearDiagnosticArtifacts(7L,10L,List.of(100L))).isEqualTo(1);
            });
            assertThat(units.failedDiagnostics(SCOPE,"root",0,100)).isEmpty();
            assertThat(receiptMapper.findArtifactRetentionCandidates(7L,10L,NOW,null,null,100)).isEmpty();
        }
    }

    @Test void actualRawReuseAcrossReceiptsKeepsNewAttemptDiagnosticOwnershipAndOriginalRawHistory() {
        missingRootSource(); normalReuseRaw=true;
        try(var fixture=fixture(false)) {
            var facts=units.failedDiagnostics(SCOPE,"root",0,100); assertThat(facts).hasSize(1);
            var fact=facts.getFirst(); assertThat(fact.attempt()).isEqualTo(2); assertThat(fact.stageReceiptId()).isEqualTo(403L); assertThat(fact.rawStageReceiptId()).isEqualTo(401L);
            var evidence=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).toList();
            assertThat(evidence).hasSize(2); assertThat(evidence.get(0).fileCode()).isNotEqualTo(evidence.get(1).fileCode());
            assertThat(evidence.get(0).checksumSha256()).isEqualTo(evidence.get(1).checksumSha256());
            assertThat(fixture.count()).hasValue(1); // Second actual attempt went through reusePage and native File digest/relationship checks.
            assertThat(artifacts.findByRequestId(7L,10L,100L)).filteredOn(value -> value.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW)
                    .singleElement().satisfies(value -> assertThat(value.stageReceiptId()).isEqualTo(401L));
            var page=diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first());
            assertThat(page.contexts()).singleElement().satisfies(value -> assertThat(value.attempt()).isEqualTo(2));
            jdbc.update("update file_parse_execution_unit set attempt=attempt+1,generation=generation+1 where id=?",fact.unitId());
            jdbc.update("update file_parse_request set async_job_id=901,version_no=version_no+1 where id=100");
            assertThat(diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(page.entries());
            jdbc.update("update file_parse_stage_receipt set request_generation=0 where id=403");
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_stage_receipt set request_generation=1 where id=403");
            jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH' where id=401");
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_stage_receipt set stage_code='EXTRACT' where id=401");
            jdbc.update("update file_parse_artifact set stage_receipt_id=402 where artifact_id=?",fact.rawArtifactId());
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_artifact set stage_receipt_id=401,safe_summary=jsonb_set(safe_summary,'{sourceArtifactId}','\"101\"'::jsonb) where artifact_id=?",fact.rawArtifactId());
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            assertThat(fixture.count()).hasValue(1);
        }
    }

    @Test void typedContentFailurePublishesThroughActualStrategyFenceAndKeepsFallbackSelection() {
        strategySource(false);
        try(var fixture=fixture(false)) {
            var fact=units.failedDiagnostics(SCOPE,"root",0,100).getFirst();
            assertThat(fact.failureKind()).isEqualTo("CONTENT");
            var failed=units.findAttempts(SCOPE,"root").stream().filter(value -> value.unitId().equals(fact.unitId())).findFirst().orElseThrow();
            assertThat(failed.contentFailure()).isNotNull(); assertThat(failed.contentFailure().evidence().evidence()).anyMatch(value -> value.artifactId().equals(fact.evidenceArtifactId()));
            assertThat(units.findByUnitCode(SCOPE,"root").orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED);
            assertThat(diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first()).entries())
                    .allSatisfy(value -> assertThat(value.state()).isEqualTo("CONTENT_FAILED"));
            assertThat(diagnostics().productionTimeline(context(10,7),100L,"root")).extracting(FileParseDiagnosticViews.Timeline::classification).contains("CONTENT_FAILURE","SELECTED");
            assertThat(fixture.count()).hasValue(2);
        }
    }
    @Test void hardStrategyFailureKeepsRootFailedAndDoesNotRepublishTheChildDiagnosticsAsRootProof() {
        strategySource(true);
        try(var fixture=fixture(false)) {
            assertThat(units.findByUnitCode(SCOPE,"root").orElseThrow().state()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.FAILED);
            var facts=units.failedDiagnostics(SCOPE,"root",0,100); assertThat(facts).hasSize(1);
            assertThat(facts.getFirst().unitId()).isNotEqualTo(units.findByUnitCode(SCOPE,"root").orElseThrow().unitId());
            assertThat(diagnostics().production(context(10,7),100L,facts.getFirst().evidenceArtifactId(),FileParseDiagnosticViews.Filter.first()).entries())
                    .anySatisfy(value -> { assertThat(value.reason()).isEqualTo(io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Reason.INVALID_SCOPE); assertThat(value.geometry().polygon()).isEmpty(); assertThat(value.geometry().unlocatableReason()).isEqualTo("SCOPE_OUT_OF_BOUNDS"); });
            assertThat(fixture.count()).hasValue(1);
            assertThat(units.findAttempts(SCOPE,"root")).hasSize(1);
        }
    }
    private void strategySource(boolean hard) {
        normalSource=true; normalLayout=true; normalStrategy=true; normalFailure=hard; provideLayout=true; extractionVersion="1";
        Map<String,Object> field=hard?Map.of("target","/value","anchor",Map.of("text","Width 2"),"scope",Map.of("anchor",Map.of("text","Width 2"),"offset",Map.of("x",0.5,"y",0.5,"width",1,"height",1)))
                :Map.of("target","/value","anchor",Map.of("text","Absent"),"required",true);
        extractParameters=Map.of("strategies",List.of(
                Map.of("code","first","processorCode","document.layout-extract","processorVersion","2","parameters",Map.of("layoutRules",Map.of("version","v2","fields",List.of(field))),"quality",Map.of("requiredPaths",List.of("/fields/value")),"onContentFailure",List.of("FIELD_MISSING")),
                Map.of("code","second","processorCode","document.layout-extract","processorVersion","2","parameters",Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),"direction","SELF")))),"quality",Map.of("requiredPaths",List.of("/fields/value")))));
        sourceFormat("image/png",files.get("image").bytes(),"document.strategy-extract");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"IMAGES,SELECTED","PDF,SELECTED","IMAGES,CONTENT_FAILURE","PDF,CONTENT_FAILURE","IMAGES,LOW_QUALITY","PDF,LOW_QUALITY","IMAGES,HARD_ERROR","PDF,HARD_ERROR"})
    void everyFrozenPageKeepsItsActualGroupDecisionAcrossDurableSidesAndReuse(String media,String state) throws Exception {
        provideLayout=true; extractionVersion="2";
        var valid=Map.<String,Object>of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),"direction","SELF"))));
        String processor="document.layout-extract";
        if (state.equals("SELECTED")) extractParameters=valid;
        else {
            processor="document.strategy-extract"; extractionVersion="1";
            var parameters=state.equals("CONTENT_FAILURE")?missingLayout():state.equals("HARD_ERROR")
                    ?Map.<String,Object>of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),"scope",Map.of("anchor",Map.of("text","Width 2"),"offset",Map.of("x",0.5,"y",0.5,"width",1,"height",1)))))):valid;
            var first=new java.util.LinkedHashMap<String,Object>(Map.of("code","first","processorCode","document.layout-extract","processorVersion","2","parameters",parameters,
                    "quality",Map.of("minimumFieldCount",state.equals("LOW_QUALITY")?99:1)));
            first.put("onContentFailure",List.of("FIELD_MISSING"));
            extractParameters=Map.of("strategies",List.of(first,Map.of("code","second","processorCode","document.layout-extract","processorVersion","2","parameters",valid,"quality",Map.of("minimumFieldCount",1))));
        }
        if (media.equals("PDF")) {
            try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument();var out=new java.io.ByteArrayOutputStream()) {
                pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(72,144)));
                pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(144,72)));
                pdf.save(out); sourceFormat("application/pdf",out.toByteArray(),processor);
            }
        } else {
            var bytes=files.get("image").bytes(); sourceFormat("image/png",bytes,processor);
            var second=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes)); second.setRGB(0,0,0xff00ff00);
            try(var out=new java.io.ByteArrayOutputStream()) { javax.imageio.ImageIO.write(second,"png",out); secondInput("image/png",out.toByteArray()); }
        }
        try(var fixture=fixture(false,false,true)) {
            var run=service().submit(context(10,7),command(fixture,"multi-decision")); worker(fixture).runById(run.asyncJobId());
            var item=service().cases(context(10,7),run.runId()).getFirst();
            int expectedCalls=List.of("CONTENT_FAILURE","LOW_QUALITY").contains(state)?8:4;
            assertThat(fixture.count()).hasValue(expectedCalls);
            var before=formalFacts();
            var original=new java.util.LinkedHashMap<String,FileParseDiagnosticViews.Page>();
            String error=switch(state) { case "CONTENT_FAILURE" -> "REQUIRED_FIELD_MISSING"; case "LOW_QUALITY" -> "STRATEGY_QUALITY_REJECTED"; case "HARD_ERROR" -> "SCOPE_OUT_OF_BOUNDS"; default -> null; };
            var states=List.of("CONTENT_FAILURE","LOW_QUALITY").contains(state)?List.of(state,"SELECTED"):List.of(state);
            var access=new FileParseDebugDiagnosticAccess(debug,outputService(),caseSource,debugFiles, values -> { throw new AssertionError("ordinary diagnostics cannot invent native Flow Files"); });
            var durable=JSON.readTree(access.output(context(10,7),access.authorize(context(10,7),run.runId(),item.runCaseId())));
            for (String side:List.of("CANDIDATE","BASELINE")) {
                var decisions=durable.path(side.toLowerCase(java.util.Locale.ROOT)).path("decisions");
                assertThat(decisions.size()).isEqualTo(states.size());
                for (int index=0;index<states.size();index++) {
                    String prefix=state.equals("SELECTED")?"extract":index==0?"strategy:first":"strategy:second";
                    var expectedLocations=media.equals("PDF")?List.of(prefix+":page:0:pdf:0",prefix+":page:0:pdf:1"):List.of(prefix+":page:0",prefix+":page:1");
                    assertThat(JSON.convertValue(decisions.get(index).path("callLocations"),new tools.jackson.core.type.TypeReference<List<String>>() {})).containsExactlyElementsOf(expectedLocations);
                    assertThat(decisions.get(index).path("state").asText()).isEqualTo(states.get(index));
                    assertThat(decisions.get(index).path("errorCode").asText(null)).isEqualTo(index==0?error:null);
                }
                var page=diagnostics().debug(context(10,7),run.runId(),item.runCaseId(),side,FileParseDiagnosticViews.Filter.first());
                original.put(side,page);
                assertThat(page.contexts()).hasSize(states.size()*2);
                assertThat(page.contexts()).filteredOn(value -> value.state().equals(state)).hasSize(2)
                        .allSatisfy(value -> assertThat(value.errorCode()).isEqualTo(error));
                assertThat(page.entries()).isNotEmpty().allSatisfy(value -> {
                    assertThat(value.state()).isIn(states);
                    assertThat(value.errorCode()).isEqualTo(value.state().equals("SELECTED")?null:error);
                });
                assertThat(page.contexts().stream().map(FileParseDiagnosticViews.Context::location).distinct()).hasSize(states.size()*2);
                assertThat(diagnostics().debugTimeline(context(10,7),run.runId(),item.runCaseId())).filteredOn(value -> value.kind().equals("STRATEGY") && value.classification().equals(side))
                        .extracting(FileParseDiagnosticViews.Timeline::state).containsExactlyElementsOf(states);
            }
            if (state.equals("HARD_ERROR")) {
                assertThat(item.state()).isEqualTo(FileParseDebugRecords.CaseState.ERROR); // ERROR is not a reusable PASS/FAIL result.
                for (String side:List.of("CANDIDATE","BASELINE")) assertThat(diagnostics().debug(context(10,7),run.runId(),item.runCaseId(),side,FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(original.get(side).entries());
            } else {
                var resumed=service().resume(context(10,7),run.runId(),new io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands.Resume("multi-decision-reuse"));
                worker(fixture).runById(resumed.asyncJobId());
                var reused=service().cases(context(10,7),resumed.runId()).getFirst(); assertThat(reused.reusedFromRunCaseId()).isEqualTo(item.runCaseId());
                for (String side:List.of("CANDIDATE","BASELINE")) assertThat(diagnostics().debug(context(10,7),resumed.runId(),reused.runCaseId(),side,FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(original.get(side).entries());
            }
            assertThat(fixture.count()).hasValue(expectedCalls); assertThat(formalFacts()).isEqualTo(before);
        }
    }

    @Test void pdfFramesAndActualRecipeMatricesRemainPageSpecificInTerminalDiagnostics() throws Exception {
        provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),"direction","SELF"))));
        byte[] bytes;
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument(); var out=new java.io.ByteArrayOutputStream()) {
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(72,144)));
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(144,72))); pdf.save(out); bytes=out.toByteArray();
        }
        sourceFormat("application/pdf",bytes,"document.layout-extract");
        try(var fixture=fixture(false,false,true)) {
            var run=service().submit(context(10,7),command(fixture,"pdf-diagnostics")); worker(fixture).runById(run.asyncJobId());
            var item=service().cases(context(10,7),run.runId()).getFirst(); int calls=fixture.count().get();
            var page=diagnostics().debug(context(10,7),run.runId(),item.runCaseId(),"CANDIDATE",FileParseDiagnosticViews.Filter.first());
            assertThat(page.entries()).extracting(entry -> entry.geometry().pageIndex()).contains(0,1);
            assertThat(page.entries()).allSatisfy(entry -> { assertThat(entry.geometry().unlocatableReason()).isNull(); assertThat(entry.geometry().chain()).hasSize(1); });
            var selected=page.entries().stream().filter(entry -> entry.geometry().pageIndex()==1).findFirst().orElseThrow();
            var filtered=diagnostics().debug(context(10,7),run.runId(),item.runCaseId(),"CANDIDATE",new FileParseDiagnosticViews.Filter(0,100,null,null,null,selected.ruleDigest(),selected.geometry().artifactId(),1,selected.rootCode(),selected.location()));
            assertThat(filtered.entries()).isNotEmpty().allSatisfy(entry -> assertThat(entry.geometry().pageIndex()).isEqualTo(1));
            assertThat(fixture.count()).hasValue(calls);
        }
    }

    @Test void hardScopeFailurePublishesOnlyTheTriggeringPagesVerifiedTitleWithOriginalClassification() {
        normalSource=true; normalLayout=true; normalFailure=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),
                "scope",Map.of("anchor",Map.of("text","Width 2"),"offset",Map.of("x",0.5,"y",0.5,"width",1,"height",1))))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        try(var fixture=fixture(false)) {
            var fact=units.failedDiagnostics(SCOPE,"root",0,100).getFirst();
            assertThat(fact.errorCode()).isEqualTo("FILE_PARSE_LAYOUT_SCOPE_OUT_OF_BOUNDS"); assertThat(fact.failureKind()).isEqualTo("STANDARD");
            assertThat(units.findByUnitCode(SCOPE,"root").orElseThrow().contentFailure()).isNull();
            var page=diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first());
            assertThat(page.entries()).anySatisfy(entry -> {
                assertThat(entry.layer()).isEqualTo(io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Layer.TITLE);
                assertThat(entry.state()).isEqualTo("HARD_FAILED"); assertThat(entry.errorCode()).isEqualTo("FILE_PARSE_LAYOUT_SCOPE_OUT_OF_BOUNDS");
                assertThat(entry.geometry().unlocatableReason()).isNull();
            });
            assertThat(fixture.count()).hasValue(1);
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.RULE_REPLAY)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void timelineReadsNativeWaitAndUnknownDispatchWithoutReplayingProvider() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"diagnostic-wait"));
            fixture.onCall().set(() -> jdbc.update("update file_parse_resource_pool_state set window_admissions=100000"));
            var worker=worker(fixture); worker.runById(run.asyncJobId());
            var item=service().cases(context(10,7),run.runId()).getFirst();
            assertThat(diagnostics().debugTimeline(context(10,7),run.runId(),item.runCaseId())).anySatisfy(value -> {
                assertThat(value.state()).isEqualTo("WAITING_RESOURCE"); assertThat(value.nextRunAt()).isNotNull();
            });
            var job=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow(); clock.now=job.nextRunAt();
            fixture.onCall().set(() -> { throw new AssertionError("unknown controlled provider outcome"); });
            jdbc.update("update file_parse_resource_pool_state set window_admissions=0"); worker.runById(run.asyncJobId());
            int calls=fixture.count().get();
            assertThat(diagnostics().debugTimeline(context(10,7),run.runId(),item.runCaseId())).anySatisfy(value -> {
                assertThat(value.kind()).isEqualTo("OCR_CALL"); assertThat(value.state()).isEqualTo("UNKNOWN");
            });
            assertThat(fixture.count()).hasValue(calls);
        }
    }

    @Test void directRootContentDiagnosticsKeepIndependentAttemptAssociationAndCannotBecomeReplaySources() {
        normalSource=true; normalLayout=true; normalFailure=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Absent"),"required",true))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        try(var fixture=fixture(false)) {
            var failure=units.findByUnitCode(SCOPE,"root").orElseThrow();
            assertThat(failure.contentFailure()).isNull(); assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING");
            assertThat(failure.retryable()).isFalse();
            var facts=units.failedDiagnostics(SCOPE,"root",0,100); assertThat(facts).hasSize(1);
            var fact=facts.getFirst(); assertThat(fact.unitId()).isEqualTo(failure.unitId()); assertThat(fact.attempt()).isEqualTo(failure.attempt());
            var page=diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first());
            assertThat(page.entries()).anySatisfy(entry -> assertThat(entry.reason()).isEqualTo(io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Reason.MISSING_ANCHOR));
            assertThat(artifacts.findByRequestId(7L,10L,100L)).noneMatch(artifact -> artifact.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON);
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.RULE_REPLAY)).isInstanceOf(RuntimeException.class);
            assertThat(units.failedDiagnostics(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,20L,100L),"root",0,100)).isEmpty();
            assertThatThrownBy(() -> diagnostics().production(context(20,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            int count=fixture.count().get();
            jdbc.update("update file_parse_execution_unit set attempt=attempt+1,generation=generation+1 where id=?",failure.unitId());
            jdbc.update("update file_parse_request set async_job_id=901,version_no=version_no+1 where id=100");
            assertThat(diagnostics().failureHistory(context(10,7),100L,"root",0,100).entries()).containsExactly(fact);
            assertThat(diagnostics().productionTimeline(context(10,7),100L,null)).extracting(FileParseDiagnosticViews.Timeline::kind).contains("ROOT","RECEIPT");
            assertThat(diagnostics().production(context(10,7),100L,fact.evidenceArtifactId(),FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(page.entries());
            assertThat(fixture.count()).hasValue(count);
        }
    }

    @Test void normalRegisteredLayoutEvidenceAndRuleReplayShareOriginalProvenance() {
        normalSource=true; normalLayout=true; normalCrop=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/width","anchor",Map.of("text","Width 2"),"direction","SELF"))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        try(var fixture=fixture(false)) {
            var evidence=artifacts.findByRequestId(7L,10L,100L).stream().filter(value -> value.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE
                    && "layout-diagnostics-v2".equals(value.safeSummary().get("schema"))).findFirst().orElseThrow();
            int count=fixture.count().get(); var formal=formalFacts();
            var page=diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first());
            assertThat(page.entries()).isNotEmpty().allSatisfy(entry -> {
                assertThat(entry.geometry().unlocatableReason()).isNull();
                assertThat(entry.geometry().artifactId()).isEqualTo(101L);
                assertThat(entry.geometry().chain()).hasSize(2);
                assertThat(entry.geometry().polygon().stream().mapToDouble(FileParseDiagnosticViews.Point::x).max().orElseThrow()).isEqualTo(.5);
                assertThat(entry.rawArtifactId()).isEqualTo(raw.artifactId());
            });
            var compare=command(fixture,"replay-evidence");
            var replay=new io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands.Submit(compare.idempotencyKey(),FileParseDebugRecords.Mode.RULE_REPLAY,compare.cases());
            var run=service().submit(context(10,7),replay); worker(fixture).runById(run.asyncJobId());
            var item=service().cases(context(10,7),run.runId()).getFirst();
            var replayPage=diagnostics().debug(context(10,7),run.runId(),item.runCaseId(),"CANDIDATE",FileParseDiagnosticViews.Filter.first());
            assertThat(replayPage.entries()).hasSameSizeAs(page.entries()).allSatisfy(entry -> { assertThat(entry.state()).isEqualTo("SELECTED"); assertThat(entry.errorCode()).isNull(); });
            assertThat(fixture.count()).hasValue(count); assertThat(formalFacts()).isEqualTo(formal);
            org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> diagnostics().production(context(10,7),100L,evidence.artifactId(),FileParseDiagnosticViews.Filter.first())).isInstanceOf(SecurityException.class);
        }
    }
    @Test void terminalAndReusedDiagnosticsUseRealOwnedEvidenceWithNoProviderCallsAndFreshAuthority() {
        provideLayout = true; extractionVersion = "2";
        extractParameters = Map.of("layoutRules", Map.of("version", "v2", "fields", List.of(Map.of(
                "target", "/value", "anchor", Map.of("text", "Width 2"), "direction", "SELF"))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
        try (var fixture = fixture(false,false,true)) {
            var run = service().submit(context(10,7), command(fixture, "diagnostics"));
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7),run.runId()).getFirst();
            int before = fixture.count().get(); var formal = formalFacts();
            var page = diagnostics().debug(context(10,7), run.runId(), item.runCaseId(), "CANDIDATE", FileParseDiagnosticViews.Filter.first());
            assertThat(page.entries()).isNotEmpty();
            assertThat(page.entries()).allSatisfy(entry -> assertThat(entry.sourceArtifactId()).isNotNull());
            assertThat(fixture.count()).hasValue(before); assertThat(formalFacts()).isEqualTo(formal);
            assertThat(diagnostics().debugTimeline(context(10,7),run.runId(),item.runCaseId()).stream().map(FileParseDiagnosticViews.Timeline::state))
                    .contains("SUCCEEDED");
            assertThatThrownBy(() -> diagnostics().debug(context(20,7),run.runId(),item.runCaseId(),"CANDIDATE",FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> diagnostics().debug(context(10,8),run.runId(),item.runCaseId(),"CANDIDATE",FileParseDiagnosticViews.Filter.first())).isInstanceOf(RuntimeException.class);
            var resumed = service().resume(context(10,7),run.runId(), new io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands.Resume("diagnostics-resume"));
            worker(fixture).runById(resumed.asyncJobId());
            var reused = service().cases(context(10,7),resumed.runId()).getFirst();
            assertThat(reused.reusedFromRunCaseId()).isNotNull();
            assertThat(diagnostics().debug(context(10,7),resumed.runId(),reused.runCaseId(),"CANDIDATE",FileParseDiagnosticViews.Filter.first()).entries()).isEqualTo(page.entries());
            assertThat(diagnostics().debugTimeline(context(10,7),resumed.runId(),reused.runCaseId()).stream().map(FileParseDiagnosticViews.Timeline::kind)).contains("REUSED_FROM");
            assertThat(diagnostics().debugSource(context(10,7),resumed.runId(),reused.runCaseId(),selectedInputs.getFirst()).bytes()).isNotEmpty();
            Long rawFile=page.entries().stream().map(FileParseDiagnosticViews.Entry::debugRawFileId).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            assertThat(diagnostics().debugTechnical(context(10,7),resumed.runId(),reused.runCaseId(),rawFile).contentType()).isEqualTo("application/json");
            assertThatThrownBy(() -> diagnostics().debugTechnical(context(20,7),resumed.runId(),reused.runCaseId(),rawFile)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> diagnostics().debugTechnical(context(10,7),resumed.runId(),reused.runCaseId(),999999L)).isInstanceOf(RuntimeException.class);
            org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> diagnostics().debugSource(context(10,7),resumed.runId(),reused.runCaseId(),selectedInputs.getFirst())).isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> diagnostics().debugTechnical(context(10,7),resumed.runId(),reused.runCaseId(),rawFile)).isInstanceOf(SecurityException.class);
            assertThat(fixture.count()).hasValue(before);
        }
    }
}
