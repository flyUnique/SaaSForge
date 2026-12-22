package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugSourceSelectionPostgresTest extends FileParseDebugRunPostgresSupport {
    FileParseDebugSourceSelectionQuery catalog() {
        return new FileParseDebugSourceSelectionQuery(caseSource,targets,units,artifacts,groups,relations,receipts,preprocess,
                new FileParseExpectedChildPlanner(null,null,null,null,JSON),JSON);
    }
    void normalLayoutSource() {
        normalSource=true; normalLayout=true; normalCrop=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Invoice"),"direction","SELF"))));
        sourceFormat("image/png",files.get("image").bytes(),"document.layout-extract");
    }
    @Test void missingPreprocessProducerDisablesPageAndReplayAndStillRejectsAdmission() {
        normalLayoutSource();
        try (var fixture = fixture(false)) {
            var before = catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100);
            assertThat(before.pages()).isNotEmpty().allSatisfy(page -> assertThat(page.selectable()).isTrue());
            jdbc.update("delete from file_parse_preprocess_unit_output");
            jdbc.update("delete from file_parse_preprocess_unit");
            var unavailable = catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100);
            assertThat(unavailable.pages()).isNotEmpty().allSatisfy(page -> {
                assertThat(page.selectable()).isFalse();
                assertThat(page.availability()).isEqualTo("PREPROCESS_PRODUCER_UNAVAILABLE");
            });
            assertThat(unavailable.replay()).isNotEmpty().allSatisfy(value -> assertThat(value.selectable()).isFalse());
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.RULE_REPLAY))
                    .isInstanceOf(RuntimeException.class).hasMessageContaining("PREPROCESS_UNIT");
        }
    }
    @Test void actualProducerChoicesFeedExistingPrepareAndImmutableCasePublicationWithoutProviderCalls() {
        normalLayoutSource();
        try(var fixture=fixture(false)) {
            int calls=fixture.count().get(); long facts=jdbc.queryForObject("select count(*) from file_parse_artifact",Long.class);
            var roots=catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.RULE_REPLAY,0,20);
            assertThat(roots.entries()).hasSize(1); var root=roots.entries().getFirst();
            assertThat(root.rootCode()).isEqualTo("root"); assertThat(root.groupId()).isEqualTo(units.findByUnitCode(SCOPE,"root").orElseThrow().plan().groupId());
            var options=catalog().items(context(10,7),100L,root.rootCode(),FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100);
            assertThat(options.requiresAdmission()).isTrue(); assertThat(options.pages()).hasSize(1);
            assertThat(options.replay()).anyMatch(value -> value.role()==FileParseArtifactRole.OCR_RAW && value.selectable());
            var raw=options.replay().stream().filter(value -> value.role()==FileParseArtifactRole.OCR_RAW && value.selectable()).toList();
            assertThat(raw.getFirst().pageArtifactIds()).containsExactly(options.pages().getFirst().artifactId());
            var selection=new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(root.groupId(),root.rootCode(),
                    options.pages().stream().map(value -> value.artifactId()).toList(),raw.stream().map(value -> value.artifactId()).toList())));
            assertThat(caseSource.prepareCaseHttp(context(10,7),selection,FileParseDebugRecords.Mode.RULE_REPLAY).selection()).isEqualTo(selection);
            assertThat(fixture.count()).hasValue(calls); assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact",Long.class)).isEqualTo(facts);
            var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("catalog-case","",List.of()));
            var revision=cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(0,selection,FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree("{}"),FileParseGoldenAssertions.exact()));
            assertThat(cases.frozen(revision).selection()).isEqualTo(selection);
            var choices=command(fixture,"catalog-choice-template").cases().getFirst().targets().stream()
                    .filter(value -> value.side()==io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE).toList();
            var run=service().submit(context(10,7),new io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands.Submit("catalog-native-run",FileParseDebugRecords.Mode.RULE_REPLAY,
                    List.of(new io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands.CaseSelection(revision.revisionId(),choices))));
            assertThat(service().cases(context(10,7),run.runId()).getFirst().revisionId()).isEqualTo(revision.revisionId());
            for(var ctx:List.of(context(20,7),context(10,8))) {
                assertThatThrownBy(() -> catalog().roots(ctx,100L,FileParseDebugRecords.Mode.RULE_REPLAY,0,20)).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> catalog().items(ctx,100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100)).isInstanceOf(RuntimeException.class);
            }
            org.mockito.Mockito.doThrow(new SecurityException("revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThatThrownBy(() -> catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.RULE_REPLAY,0,20)).isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100)).isInstanceOf(SecurityException.class);
            assertThat(fixture.count()).hasValue(calls);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"ORIGINAL_FILE","PROFILE","REQUEST"})
    void catalogRechecksOriginalFileProfileAndRequestAuthority(String change) {
        normalLayoutSource();
        try(var fixture=fixture(false)) {
            assertThat(catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.PARSE_COMPARE,0,20).entries()).hasSize(1);
            int calls=fixture.count().get();
            if (change.equals("ORIGINAL_FILE")) jdbc.update("update file_asset set deleted_at=? where file_code='image'",java.sql.Timestamp.from(NOW));
            else if (change.equals("PROFILE")) jdbc.update("update file_parse_profile set status='DISABLED' where app_id=10");
            else jdbc.update("delete from file_parse_request where id=100 and tenant_id=7 and source_app_id=10");
            assertThatThrownBy(() -> catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.PARSE_COMPARE,0,20)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.PARSE_COMPARE,0,0,100)).isInstanceOf(RuntimeException.class);
            assertThat(fixture.count()).hasValue(calls);
        }
    }
    @Test void actualPdfGroupsAndPagesHaveStableCursorsAndPartialSelectionsUseRealCoverage() throws Exception {
        normalSource=true; normalLayout=true; normalPdf=true; normalSecondRoot=true; provideLayout=true; extractionVersion="2";
        extractParameters=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Invoice"),"direction","SELF"))));
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument();var out=new java.io.ByteArrayOutputStream()) {
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(72,144)));
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(144,72))); pdf.save(out);
            sourceFormat("application/pdf",out.toByteArray(),"document.layout-extract");
        }
        try(var fixture=fixture(false)) {
            int calls=fixture.count().get();
            var first=catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.RULE_REPLAY,0,1);
            assertThat(first.hasMore()).isTrue(); assertThat(first.entries()).hasSize(1);
            var next=catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.RULE_REPLAY,first.nextAfterId(),1);
            assertThat(next.hasMore()).isFalse(); assertThat(next.entries().getFirst().rootCode()).isEqualTo("root.second");
            assertThat(next.entries().getFirst().groupId()).isNotEqualTo(first.entries().getFirst().groupId());
            var page0=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,1);
            assertThat(page0.pages().getFirst().pageIndex()).isZero(); assertThat(page0.hasMorePages()).isTrue();
            var page1=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,page0.nextPageOffset(),0,100);
            assertThat(page1.pages()).hasSize(1); var selected=page1.pages().getFirst();
            assertThat(selected.pageIndex()).isEqualTo(1); assertThat(selected.rootOrder()).isEqualTo(1); assertThat(selected.groupItemOrder()).isEqualTo(1);
            var raw=page1.replay().stream().filter(value -> value.selectable() && value.role()==FileParseArtifactRole.OCR_RAW && value.pageArtifactIds().equals(List.of(selected.artifactId()))).findFirst().orElseThrow();
            var selection=new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(page1.root().groupId(),"root",List.of(selected.artifactId()),List.of(raw.artifactId()))));
            assertThat(caseSource.prepareCaseHttp(context(10,7),selection,FileParseDebugRecords.Mode.RULE_REPLAY).completeness()).isEqualTo("PARTIAL_DEBUG");
            var seen=new java.util.ArrayList<Long>(); long cursor=0; boolean more;
            do { var scan=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,cursor,1);
                seen.addAll(scan.replay().stream().map(value -> value.artifactId()).toList()); more=scan.hasMoreReplay();
                if (more) { assertThat(scan.nextReplayAfterId()).isGreaterThan(cursor); cursor=scan.nextReplayAfterId(); }
            } while(more);
            assertThat(seen).doesNotHaveDuplicates().contains(raw.artifactId()); assertThat(fixture.count()).hasValue(calls);
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"MISSING","RESULT","HARD","GROUP"})
    void missingTamperedOrHardFailedProducersNeverBecomeSelectable(String change) {
        normalLayoutSource();
        try(var fixture=fixture(false)) {
            if(change.equals("MISSING")) jdbc.update("update file_parse_execution_unit set created_artifact_ids='[]'::jsonb where unit_code='root'");
            else if(change.equals("RESULT")) jdbc.update("update file_parse_execution_unit set result_digest=? where unit_code='root'","f".repeat(64));
            else if(change.equals("HARD")) jdbc.update("update file_parse_execution_unit set state='FAILED',error_code='TEST_HARD',failure_kind=null,retryable=false where unit_code='root'");
            else jdbc.update("delete from file_parse_group_item where group_id=201");
            if(change.equals("RESULT")) assertThatThrownBy(() -> catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100)).isInstanceOf(IllegalStateException.class);
            else {
                var options=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100);
                assertThat(options.replay()).isNotEmpty().allSatisfy(value -> assertThat(value.selectable()).isFalse());
            }
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.RULE_REPLAY)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void typedContentFailureRequiresItsActualWitnessAndCannotBePromotedWithoutProof() {
        normalSource=true; normalLayout=true; normalStrategy=true; provideLayout=true; extractionVersion="1";
        var missing=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Absent"),"required",true))));
        var success=Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/value","anchor",Map.of("text","Width 2"),"direction","SELF"))));
        extractParameters=Map.of("strategies",List.of(Map.of("code","first","processorCode","document.layout-extract","processorVersion","2","parameters",missing,"quality",Map.of("requiredPaths",List.of("/fields/value")),"onContentFailure",List.of("FIELD_MISSING")),
                Map.of("code","second","processorCode","document.layout-extract","processorVersion","2","parameters",success,"quality",Map.of("requiredPaths",List.of("/fields/value")))));
        sourceFormat("image/png",files.get("image").bytes(),"document.strategy-extract");
        try(var fixture=fixture(false)) {
            var options=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100);
            var failed=options.replay().stream().filter(value -> "FAILED".equals(value.producerState()) && value.selectable()).findFirst().orElseThrow();
            var selection=new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(options.root().groupId(),"root",failed.pageArtifactIds(),List.of(failed.artifactId()))));
            caseSource.prepareCaseHttp(context(10,7),selection,FileParseDebugRecords.Mode.RULE_REPLAY);
            jdbc.update("update file_parse_execution_unit set failure_digest=? where id=?","f".repeat(64),failed.producerUnitId());
            assertThatThrownBy(() -> catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.RULE_REPLAY,0,0,100)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selection,FileParseDebugRecords.Mode.RULE_REPLAY)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void boundedSelectorsAndEmptyCatalogHaveExplicitStates() {
        var root=units.findByUnitCode(SCOPE,"root").orElseThrow();
        assertThat(catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.PARSE_COMPARE,root.unitId(),100).availability()).isEqualTo("NO_ROOTS_ON_THIS_PAGE");
        assertThatThrownBy(() -> catalog().roots(context(10,7),100L,FileParseDebugRecords.Mode.PARSE_COMPARE,0,101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.PARSE_COMPARE,20_001,0,1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> artifacts.findByRequestIdBounded(7L,10L,100L,20_002)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void lifecycleAuthorizesTheObservedRevisionEvenIfCurrentPointerMovesAgain() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("lifecycle-observed","",List.of()));
        var first=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        var blockedDigest=new java.util.concurrent.atomic.AtomicReference<String>();
        var guarded=org.mockito.Mockito.spy(caseSource);
        org.mockito.Mockito.doAnswer(call -> {
            var source=(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource)call.getArgument(1);
            if (source.sourceDigest().equals(blockedDigest.get())) throw new SecurityException("OBSERVED_SOURCE_REVOKED");
            return call.callRealMethod();
        }).when(guarded).authorizeCaseLifecycleHttp(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        var repository=(io.saasforge.fileparsing.port.FileParseDebugRepository)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class[]{io.saasforge.fileparsing.port.FileParseDebugRepository.class},(proxy,method,args) -> {
            try {
                if (method.getName().equals("revisionLifecycle")) {
                    var observed=cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(1,selection(),FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),FileParseGoldenAssertions.exact()));
                    var fact=debug.revisionLifecycle(first.scope(),first.revisionId());
                    cases.append(context(10,7),owner.caseId(),append(2,"{}"));
                    blockedDigest.set(cases.frozen(observed).sourceDigest()); return fact;
                }
                return method.invoke(debug,args);
            } catch(java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
        });
        var reader=new io.saasforge.fileparsing.application.debug.FileParseDebugCaseService(repository,guarded,debugFiles,new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator(),
                tx,JSON,java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC),ids::incrementAndGet);
        assertThatThrownBy(() -> reader.lifecycle(context(10,7),first.revisionId())).isInstanceOf(SecurityException.class).hasMessage("OBSERVED_SOURCE_REVOKED");
    }
    private FileParseDebugCaseCommands.Append append(long version,String expected) {
        return new FileParseDebugCaseCommands.Append(version,selection(),FileParseDebugRecords.Mode.RULE_REPLAY,JSON.readTree(expected),FileParseGoldenAssertions.exact());
    }
    @Test void lifecycleReadsActualRetireActionAndCurrentOwningCaseCasWithoutChangingRevisionContent() {
        var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("lifecycle-facts","",List.of()));
        var first=cases.append(context(10,7),owner.caseId(),append(0,"{}"));
        var second=cases.append(context(10,7),owner.caseId(),append(1,"{}"));
        var before=cases.lifecycle(context(10,7),first.revisionId());
        assertThat(before.isRetired()).isFalse(); assertThat(before.retiredAt()).isNull(); assertThat(before.caseVersion()).isEqualTo(2);
        cases.retire(context(10,7),first.revisionId(),before.caseVersion());
        var retired=cases.lifecycle(context(10,7),first.revisionId());
        assertThat(retired.isRetired()).isTrue(); assertThat(retired.retiredAt()).isEqualTo(NOW); assertThat(retired.caseVersion()).isEqualTo(3);
        assertThat(retired.currentRevisionId()).isEqualTo(second.revisionId()); assertThat(retired.isCurrent()).isFalse();
        assertThat(cases.revision(context(10,7),first.revisionId()).sourceDigest()).isEqualTo(first.sourceDigest());
        assertThat(cases.revision(context(10,7),first.revisionId()).expectedDigest()).isEqualTo(first.expectedDigest());
        cases.archive(context(10,7),owner.caseId(),retired.caseVersion());
        var archived=cases.lifecycle(context(10,7),second.revisionId());
        assertThat(archived.caseArchived()).isTrue(); assertThat(archived.caseVersion()).isEqualTo(4);
        assertThat(archived.isRetired()).isFalse(); assertThat(archived.isCurrent()).isTrue();
        for(var ctx:List.of(context(20,7),context(10,8))) assertThatThrownBy(() -> cases.lifecycle(ctx,first.revisionId())).isInstanceOf(RuntimeException.class);
    }
}
