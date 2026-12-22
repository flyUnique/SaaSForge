package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalPlanner;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** These are internal pure evaluations, not execution/adoption proofs. Worker fencing is tested separately. */
class FileParseRuleReplayEngineTest {
    @Test void savedProcessorRawRunsLayoutMapNormalizationAndProducesLiteralValuesAndProvenance() {
        var f = new Fixture();
        var old = f.evaluate("Old",f.map());
        var changed = f.evaluate("New",f.map());
        assertThat(old.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(changed.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(changed.counts()).isEqualTo(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(1,1));
        assertThat(changed.transformations()).anyMatch(trace -> trace.sourceRefs().equals(List.of("artifact:100")));
        assertThat(changed.issues()).isEmpty();
        assertThat(changed.completeness()).isEqualTo("PARTIAL_DEBUG");
        assertThat(f.ocr.requests).hasSize(1);
        assertThat(f.ocr.stored).hasSize(f.writes);
        assertThat(f.ocr.artifacts).hasSize(f.artifacts);
        assertThat(f.ocr.relations).hasSize(f.relations);
    }
    @Test void extractedFrontierKeepsRawProjectionUntilTheLaterStageRuns() {
        var f=new Fixture();var plan=f.plan("New",f.map());
        var extracted=f.engine.extract(plan,f.source,id->f.ocr.contents.get(f.raw.fileCode()));
        assertThat(extracted.candidates()).hasSize(1);
        assertThat(extracted.candidates().getFirst().value().path("fields").has("amount")).isTrue();
        assertThat(extracted.candidates().getFirst().value().has("amount")).isFalse();
        assertThat(extracted.transformations()).isEmpty();
        assertThat(extracted.issues()).noneMatch(issue->issue.code().equals("OUTPUT_SCHEMA_INVALID"));
        assertThat(f.engine.evaluate(plan,f.source,id->f.ocr.contents.get(f.raw.fileCode())).candidates().getFirst().value().path("amount").isNumber()).isTrue();
    }
    @Test void ordinaryPureSegmentsUseOnlyTheFrozenStagesAndValidateSchemaAtTheFinalFrontier() {
        var f=new Fixture();var plan=f.plan("New",f.map());
        var extracted=f.engine.extract(plan,f.source,id->f.ocr.contents.get(f.raw.fileCode()));
        var normalized=f.engine.projectStages(plan,f.source.completeness(),extracted.candidates(),extracted.issues(),List.of(plan.stages().getFirst()),false);
        assertThat(normalized.issues()).noneMatch(issue->issue.code().equals("OUTPUT_SCHEMA_INVALID"));
        var mapped=f.engine.projectStages(plan,f.source.completeness(),normalized.candidates(),normalized.issues(),plan.stages().subList(1,plan.stages().size()),true);
        assertThat(mapped.candidates().getFirst().value()).isEqualTo(f.evaluate("New",f.map()).candidates().getFirst().value());
        var unowned=new StageDefinition(FileParseStageCode.CLEAN,"builtin.clean","1","route",1,false,Map.of());
        assertThatThrownBy(()->f.engine.projectStages(plan,f.source.completeness(),extracted.candidates(),extracted.issues(),List.of(unowned),false)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void technicalPlannerRejectsUnboundPreparedTargetsInsteadOfRebindingThem() {
        var f = new Fixture();
        var target = f.target("New",f.map());
        var definition = target.definition();
        int index = java.util.stream.IntStream.range(0,definition.stages().size())
                .filter(i -> FileParseProjectionTransformRegistry.STAGES.contains(definition.stages().get(i).stageCode()))
                .findFirst().orElseThrow();
        var stage = definition.stages().get(index);
        var bare = definition.withStage(index,new StageDefinition(stage.stageCode(),stage.processorCode(),stage.processorVersion(),
                stage.routePolicyCode(),stage.weight(),false,stage.safeParameters()));
        for (var kind : FileParseDebugTarget.Kind.values()) {
            var unbound = new FileParseDebugTarget(kind,target.profileId(),target.versionId(),target.rowVersion(),
                    kind == FileParseDebugTarget.Kind.PUBLISHED ? null : target.authorId(),
                    CanonicalJson.sha256Hex(bare.toSnapshotJson(f.ocr.mapper)),bare);
            assertThatThrownBy(() -> f.planner.prepare(f.source,unbound,FileParseDebugRecords.Mode.RULE_REPLAY,null))
                    .hasMessageContaining("publication binding");
        }
    }

    @Test void missingRuleDoesNotPoisonNewRuleAndSchemaFailureRemainsBlocking() {
        var f = new Fixture();
        assertThat(f.evaluate("Absent",f.map()).issues()).anyMatch(issue -> issue.code().equals("REQUIRED_FIELD_MISSING") && issue.blocking());
        assertThat(f.evaluate("New",f.map()).issues()).isEmpty();
        assertThat(f.evaluate("New",List.of()).issues()).anyMatch(issue -> issue.code().equals("OUTPUT_SCHEMA_INVALID") && issue.blocking());
    }
    @Test void failsClosedOnCorruptedBytesMissingSourceAndUnsupportedNonPureExtraction() {
        var f = new Fixture();
        var plan = f.plan("New",f.map());
        assertThatThrownBy(() -> f.engine.evaluate(plan,f.source,id -> new io.saasforge.fileparsing.port.FileParseArtifactContent(
                f.raw.fileCode(),"raw.json","application/json",2,f.raw.checksumSha256(),"{}".getBytes())))
                .hasMessageContaining("SOURCE_BYTES_CHANGED");
        assertThatThrownBy(() -> f.engine.evaluate(plan,f.source,id -> null)).hasMessageContaining("SOURCE_BYTES_CHANGED");
        var target = f.target("New",f.map());
        var badDefinition = target.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,"custom.remote","1","route",1,false,Map.of()));
        var bad = new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),badDefinition);
        assertThatThrownBy(() -> f.planner.prepare(f.source,bad,FileParseDebugRecords.Mode.RULE_REPLAY,null)).hasMessageContaining("EXTRACT_UNSUPPORTED");
    }
    @Test void roundTripAndCallSelectionFreezeExactRootInputSchemaAndRuleOrder() {
        var f = new Fixture();
        var technical = f.plan("New",f.map());
        var target = f.target("New",f.map());
        var envelope = f.ocr.mapper.createObjectNode().set(FileParseDebugTechnicalPlan.KEY,f.ocr.mapper.valueToTree(technical));
        var side = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,301L,f.source.sourceDigest(),List.of(100L),target,envelope,List.of());
        var restored = FileParseDebugTechnicalPlan.parse(side);
        assertThat(restored.digest()).isEqualTo(technical.digest());
        var root = restored.roots().getFirst(); var call = root.calls().getFirst();
        var selection = new FileParseDebugTechnicalPlan.CallSelection(side.selection(),root.rootCode(),call.location(),call.digest());
        assertThat(restored.require(selection).inputArtifactIds()).containsExactly(100L);
        assertThatThrownBy(() -> restored.require(new FileParseDebugTechnicalPlan.CallSelection(side.selection(),"another-root",call.location(),call.digest())))
                .hasMessageContaining("TECHNICAL_PLAN_INVALID");
        assertThatThrownBy(() -> restored.require(new FileParseDebugTechnicalPlan.CallSelection(side.selection(),root.rootCode(),call.location(),"f".repeat(64))))
                .hasMessageContaining("TECHNICAL_PLAN_INVALID");
        assertThat(f.plan("Old",f.map()).digest()).isNotEqualTo(technical.digest());
    }
    @Test void lowerProfileByteLimitAndUnknownTransformAreRejectedBeforeAnyReplayRead() {
        var f = new Fixture();
        var target = f.target("New",f.map());
        var old = target.definition();
        var tiny = new FileParseProfileDefinition(old.appId(),old.profileCode(),old.displayName(),old.versionNo(),old.businessHandlerCode(),
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),10,10,1000000),old.stages(),old.outputSchema(),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        var bounded = new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),tiny);
        assertThatThrownBy(() -> f.engine.evaluate(f.planner.prepare(f.source,bounded,FileParseDebugRecords.Mode.RULE_REPLAY,null),f.source,id -> f.ocr.contents.get(f.raw.fileCode())))
                .hasMessageContaining("BUDGET");
        var unknown = new StageDefinition(FileParseStageCode.MAP,"unknown.pure","1","route",1,false,Map.of());
        assertThatThrownBy(() -> f.target("New",List.of(unknown))).hasMessageContaining("unavailable");
    }
    @Test void savedNativeJsonAndAiSnapshotsUseTargetPureMappingAndRetainRealSnapshotReferences() {
        for (var role:List.of(FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.AI_RAW,FileParseArtifactRole.NATIVE_TEXT)) {
            var f = new Fixture();
            String processor=role==FileParseArtifactRole.AI_RAW ? "builtin.document-multimodal-ai-extract-v1" : "builtin.native-extract";
            JsonNode body=role==FileParseArtifactRole.AI_RAW ? f.ocr.mapper.readTree("{\"output\":{\"amount\":\"2500\"}}")
                    : role==FileParseArtifactRole.NATIVE_TEXT ? f.ocr.mapper.readTree("{\"amount\":\"2500\"}") : FileParseNativeContent.candidate("application/json","{\"amount\":\"2500\"}".getBytes());
            String path=role==FileParseArtifactRole.AI_RAW ? "/amount" : "/fields/amount";
            var snapshot=f.snapshot(role,processor,body);
            var map=new StageDefinition(FileParseStageCode.MAP,"builtin.map","1","route",1,false,Map.of("rules",Map.of("version","v1","fields",
                    List.of(Map.of("id","amount","source",path,"target","/amount","type","decimal","factor","0.01","required",true)))));
            var target=f.target("New",List.of(map));
            var definition=target.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,processor,"1","route",1,false,Map.of()));
            target=new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),definition);
            var plan=f.planner.prepare(snapshot,target,FileParseDebugRecords.Mode.RULE_REPLAY,null);
            var actual=f.engine.evaluate(plan,snapshot,id -> f.ocr.contents.get("snapshot"));
            assertThat(actual.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25.00");
            assertThat(actual.issues()).isEmpty();
            assertThat(actual.candidates().getFirst().sourceRefs()).containsExactly("artifact:100");
        }
    }
    @Test void replayConsumesRegisteredCustomPureImplementationAndRejectsImplementationDrift() {
        var f=new Fixture();
        var digest=new java.util.concurrent.atomic.AtomicReference<>("a".repeat(64));
        var plugin=new io.saasforge.fileparsing.port.FileParseProjectionTransform() {
            public io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor descriptor() {
                return new io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor("custom.double","1",digest.get(),FileParseStageCode.MAP,
                        f.ocr.mapper.readTree("{\"type\":\"object\"}"),io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
            }
            public io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Result execute(io.saasforge.fileparsing.core.transform.FileParseProjectionInput input) {
                var rules=f.ocr.mapper.readTree("{\"version\":\"v1\",\"fields\":[{\"id\":\"double\",\"source\":\"/fields/amount\",\"target\":\"/amount\",\"type\":\"decimal\",\"factor\":\"2\"}]}");
                return new io.saasforge.fileparsing.core.transform.FileParseTransformEngine(f.ocr.mapper).map(input.candidates().getFirst().value(),rules);
            }
        };
        var registry=new FileParseProjectionTransformRegistry(List.of(plugin),f.ocr.mapper);
        var planner=new FileParseDebugTechnicalPlanner(registry,new FileParsePreprocessRegistry(List.of()),OcrExecutionProfileRegistry.empty(),f.ocr.mapper);
        var target=f.target("New",List.of());
        var old=target.definition(); var stages=new java.util.ArrayList<>(old.stages());
        stages.add(new StageDefinition(FileParseStageCode.MAP,"custom.double","1","route",1,false,Map.of()));
        var definition=new FileParseProfileDefinition(old.appId(),old.profileCode(),old.displayName(),old.versionNo(),old.businessHandlerCode(),old.inputPolicy(),
                stages,old.outputSchema(),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        var frozen=new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),registry.freeze(definition));
        var plan=planner.prepare(f.source,frozen,FileParseDebugRecords.Mode.RULE_REPLAY,null);
        var engine=new FileParseRuleReplayEngine(registry,f.ocr.mapper);
        var outcome=engine.evaluate(plan,f.source,id -> f.ocr.contents.get(f.raw.fileCode()));
        assertThat(outcome.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(outcome.transformations()).singleElement().satisfies(trace -> assertThat(trace.sourceRefs()).containsExactly("artifact:100"));
        digest.set("b".repeat(64));
        assertThatThrownBy(() -> engine.evaluate(plan,f.source,id -> f.ocr.contents.get(f.raw.fileCode()))).hasMessageContaining("changed after registration");
    }
    @Test void rawWithFullPreprocessAncestryUsesVerifiedDirectImageInsteadOfTreatingEveryAncestorAsAPage() {
        var f=new Fixture();
        var old=f.source.roots().getFirst();
        var root=new FileParseVerifiedDebugSource.Root(old.selection(),old.unitId(),old.plan(),old.generation(),old.attempt(),
                List.of(new FileParseVerifiedDebugSource.ReplayInput(f.raw.artifactId(),50L,List.of(90L,100L))));
        var artifacts=new java.util.ArrayList<>(f.source.artifacts());
        artifacts.add(OcrParsingTestFixture.page(90L,1L,0,100,100,Map.of()));
        var manifest=f.ocr.mapper.valueToTree(Map.of("roots",List.of(root),"preprocess",List.of(),"media",List.of(),"selection",f.source.selection(),"dependencies",List.of()));
        var source=new FileParseVerifiedDebugSource(f.source.scope(),f.source.selection(),f.source.mode(),f.source.completeness(),f.source.retentionImpact(),
                artifacts,List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var actual=f.engine.evaluate(f.planner.prepare(source,f.target("New",f.map()),source.mode(),null),source,id -> f.ocr.contents.get(f.raw.fileCode()));
        assertThat(actual.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(actual.candidates().getFirst().evidence().path(0).path("sourceArtifactId").asText()).isEqualTo("100");
    }
    @Test void reorderedActualOcrRootsAggregateInProductionRootOrderWithTypedValues() {
        var f=new Fixture();
        f.ocr.artifacts.add(OcrParsingTestFixture.page(101L,1L,1,100,100,Map.of()));
        var page=f.ocr.layout.pages().getFirst();
        var blocks=page.blocks().stream().map(block -> new OcrLayout.Block(block.id(),block.kind(),block.text().equals("25.00") ? "33.00" : block.text(),
                block.confidence(),block.region(),block.readingOrder(),block.providerPath())).toList();
        f.ocr.layout=new OcrLayout(1,"test",List.of(new OcrLayout.Page("p",100,100,null,blocks,List.of(),List.of())));
        f.ocr.nativeEvidencePayload=f.ocr.mapper.writeValueAsString(Map.of("native",List.of("Old","12.50","New","33.00")));
        f.ocr.ocr().execute(f.ocr.context(FileParseStageCode.EXTRACT,Map.of()));
        var second=f.ocr.artifacts.stream().filter(a -> a.artifactRole()==FileParseArtifactRole.OCR_RAW && !a.artifactId().equals(f.raw.artifactId())).findFirst().orElseThrow();
        var roots=new java.util.ArrayList<FileParseVerifiedDebugSource.Root>();
        int index=0;
        for (var raw:List.of(f.raw,second)) {
            String code=index==0?"z":"a"; long pageId=index==0?100:101; long unit=50+index++;
            var selected=new FileParseDebugSourceSelection.Root(41L,code,List.of(pageId),List.of(raw.artifactId()));
            roots.add(new FileParseVerifiedDebugSource.Root(selected,unit,new FileParseUnitPlan(code,41L,List.of(pageId),31L,"handler","document.ocr-extract","1",Map.of(),
                    "a".repeat(64),null,FileParseUnitKind.ROOT,null),0,1,List.of(new FileParseVerifiedDebugSource.ReplayInput(raw.artifactId(),unit,List.of(pageId)))));
        }
        var tail=new java.util.ArrayList<>(f.map());
        tail.add(new StageDefinition(FileParseStageCode.AGGREGATE,"builtin.aggregate","1","route",1,false,Map.of("rules",Map.of("version","v1","collectAt","/items","arrayPolicy","APPEND"))));
        var target=f.target("New",tail); var old=target.definition();
        var definition=new FileParseProfileDefinition(old.appId(),old.profileCode(),old.displayName(),old.versionNo(),old.businessHandlerCode(),old.inputPolicy(),old.stages(),
                f.ocr.mapper.readTree("{\"type\":\"object\",\"required\":[\"items\"]}"),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
        target=new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),definition);
        for (boolean reverse:List.of(false,true)) {
            var ordered=reverse?roots.reversed():roots;
            var selection=new FileParseDebugSourceSelection(301L,ordered.stream().map(FileParseVerifiedDebugSource.Root::selection).toList());
            var manifest=f.ocr.mapper.valueToTree(Map.of("roots",ordered,"preprocess",List.of(),"media",List.of(),"selection",selection,"dependencies",List.of()));
            var source=new FileParseVerifiedDebugSource(f.source.scope(),selection,f.source.mode(),"COMPLETE_SELECTED_ROOTS",f.source.retentionImpact(),f.ocr.artifacts,List.of(),ordered,
                    List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
            var plan=f.planner.prepare(source,target,FileParseDebugRecords.Mode.RULE_REPLAY,null);
            var result=f.engine.evaluate(plan,source,id -> f.ocr.contents.get(f.ocr.artifacts.stream().filter(a -> a.artifactId().equals(id)).findFirst().orElseThrow().fileCode()));
            assertThat(result.candidates()).hasSize(1);
            assertThat(result.candidates().getFirst().value().at("/items/0/amount").decimalValue()).isEqualByComparingTo("33.00");
            assertThat(result.candidates().getFirst().value().at("/items/1/amount").decimalValue()).isEqualByComparingTo("25.00");
            assertThat(result.counts()).isEqualTo(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(2,1));
        }
        assertThat(f.ocr.requests).hasSize(2);
    }
    @Test void compareStructuredTextCallFreezesServerUseCaseRouteAndRejectsUnknownBuiltinVersion() {
        var f=new Fixture();
        var original=f.target("New",List.of());
        var extract=new StageDefinition(FileParseStageCode.EXTRACT,"structured-text.ai-extract","1","route",1,false,Map.of());
        var target=new FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),original.rowVersion(),original.authorId(),
                original.originalContentHash(),original.definition().withStage(0,extract));
        var proof=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.class);
        var dependency=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.Dependency.class);
        var useCase=org.mockito.Mockito.mock(io.saasforge.ai.core.AiUseCase.class);
        var route=new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ai","test-provider","test-profile");
        org.mockito.Mockito.when(proof.scope()).thenReturn(f.source.scope());
        org.mockito.Mockito.when(proof.targetDigest()).thenReturn(target.digest());
        org.mockito.Mockito.when(proof.mode()).thenReturn(FileParseDebugRecords.Mode.PARSE_COMPARE);
        org.mockito.Mockito.when(proof.generationPolicy()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.GenerationPolicy(
                "direct-final-v1","URL",1000,"server-text",1000,1000,2000));
        org.mockito.Mockito.when(proof.require("server-text")).thenReturn(dependency);
        org.mockito.Mockito.when(dependency.useCase()).thenReturn(useCase);
        org.mockito.Mockito.when(useCase.modelProfileCode()).thenReturn("test-profile");
        org.mockito.Mockito.when(dependency.route()).thenReturn(route);
        org.mockito.Mockito.when(proof.routes()).thenReturn(List.of(route));
        var plan=f.planner.prepare(f.source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,proof);
        assertThat(plan.roots().getFirst().calls().getFirst().routes()).containsExactly(route);
        assertThat(plan.roots().getFirst().calls().getFirst().inputArtifactIds()).containsExactly(100L);
        var unsupported=new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),
                target.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,"structured-text.ai-extract","unknown-version","route",1,false,Map.of())));
        assertThatThrownBy(() -> f.planner.prepare(f.source,unsupported,FileParseDebugRecords.Mode.RULE_REPLAY,null)).hasMessageContaining("EXTRACT_UNSUPPORTED");
    }
    @Test void providerFreePlanningAllowsNativeCompareButRejectsAnActualAiDependency() {
        var f=new Fixture();
        var original=f.target("New",List.of());
        var target=new FileParseDebugTarget(original.kind(),original.profileId(),original.versionId(),original.rowVersion(),original.authorId(),original.originalContentHash(),
                original.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,"builtin.native-extract","1","route",1,false,Map.of())));
        var dependencies=io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.providerFree(
                new io.saasforge.fileparsing.config.FileParsingProperties().getAi());
        var proof=dependencies.freeze(f.source.scope(),target,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
        dependencies.revalidate(f.source.scope(),target,proof);
        var plan=f.planner.prepare(f.source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,proof);
        assertThat(proof.dependencies()).isEmpty();
        assertThat(plan.roots().getFirst().calls().getFirst().routes()).isEmpty();
        var aiTarget=new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),
                target.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,"structured-text.ai-extract","1","route",1,false,Map.of())));
        assertThatThrownBy(() -> dependencies.freeze(f.source.scope(),aiTarget,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of()))
                .hasMessage("FILE_PARSE_DEBUG_AI_CAPABILITY_UNAVAILABLE");
    }
    @Test void standardStrategyReplaysRawWithOwnRulesAndQualityWithoutAnotherProviderCall() {
        var f = new Fixture();
        var base = f.target("New",f.map());
        var strategies = List.of(
                Map.of("code","old", "processorCode","document.layout-extract", "processorVersion","2",
                        "parameters",f.target("Old",List.of()).definition().stages().getFirst().safeParameters(),
                        "quality",Map.of("requiredPaths",List.of("/fields/absent"))),
                Map.of("code","new", "processorCode","document.layout-extract", "processorVersion","2",
                        "parameters",base.definition().stages().getFirst().safeParameters(),
                        "quality",Map.of("requiredPaths",List.of("/fields/amount"))));
        var stage = new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",strategies));
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,stage));
        var plan = f.planner.prepare(f.source,target,FileParseDebugRecords.Mode.RULE_REPLAY,null);
        assertThat(f.ocr.mapper.treeToValue(f.ocr.mapper.valueToTree(plan),FileParseDebugTechnicalPlan.class).digest()).isEqualTo(plan.digest());
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var outcome = f.engine.evaluate(plan,f.source,id -> { reads.incrementAndGet(); return f.ocr.contents.get(f.raw.fileCode()); });
        assertThat(outcome.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(outcome.issues()).noneMatch(io.saasforge.fileparsing.core.debug.FileParseDebugOutcome.Issue::blocking);
        assertThat(reads).hasValue(1);
        assertThat(f.ocr.requests).hasSize(1);
    }
    @Test void compareDefaultOcrUsesActualServerRegistryAndExplicitVendorWithoutInventedProfile() {
        var f = new Fixture();
        var a = org.mockito.Mockito.mock(io.saasforge.ocr.port.OcrProvider.class);
        var b = org.mockito.Mockito.mock(io.saasforge.ocr.port.OcrProvider.class);
        org.mockito.Mockito.when(a.providerCode()).thenReturn("vendor-a");
        org.mockito.Mockito.when(b.providerCode()).thenReturn("vendor-b");
        var providers = new io.saasforge.ocr.application.OcrProviderRegistry(List.of(a,b),"vendor-a");
        var planner = new FileParseDebugTechnicalPlanner(f.transforms,new FileParsePreprocessRegistry(List.of()),OcrExecutionProfileRegistry.empty(),providers,f.ocr.mapper,20L*1024*1024);
        var target = f.target("New",f.map());
        var deps = io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.providerFree(new io.saasforge.fileparsing.config.FileParsingProperties().getAi());
        var proof = deps.freeze(f.source.scope(),target,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
        var call = planner.prepare(f.source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,proof).roots().getFirst().calls().getFirst();
        assertThat(call.routes()).containsExactly(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ocr","vendor-a","default"));
        var parameters = new java.util.LinkedHashMap<>(target.definition().stages().getFirst().safeParameters());
        parameters.put("ocrProviderCode","vendor-b");
        var explicit = new FileParseDebugTarget(target.kind(),target.profileId(),target.versionId(),target.rowVersion(),target.authorId(),target.originalContentHash(),
                target.definition().withStage(0,new StageDefinition(FileParseStageCode.EXTRACT,"document.layout-extract","2","route",1,false,parameters)));
        var explicitProof = deps.freeze(f.source.scope(),explicit,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
        assertThat(planner.prepare(f.source,explicit,FileParseDebugRecords.Mode.PARSE_COMPARE,explicitProof).roots().getFirst().calls().getFirst().routes())
                .containsExactly(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ocr","vendor-b","default"));
        org.mockito.Mockito.verify(a,org.mockito.Mockito.never()).recognize(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(b,org.mockito.Mockito.never()).recognize(org.mockito.ArgumentMatchers.any());
    }
    @Test void structuredStrategySnapshotUsesVerifiedChildDelegateInsteadOfItsWrapper() {
        var f = new Fixture();
        var source = f.snapshot(FileParseArtifactRole.EXTRACTED_JSON,"builtin.native-extract",f.ocr.mapper.readTree("{\"fields\":{\"amount\":\"2500\"}}"));
        var original = source.roots().getFirst();
        var policy = Map.<String,Object>of("code","native", "processorCode","builtin.native-extract", "processorVersion","1",
                "parameters",Map.of(),"quality",Map.of("requiredPaths",List.of("/fields/amount")));
        var rootPlan = new FileParseUnitPlan("root",41L,List.of(100L),31L,"handler","document.strategy-extract","1",Map.of("strategies",List.of(policy)),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var childPlan = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.childPlan(rootPlan,
                io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parseFrozenRoot(rootPlan,f.ocr.mapper).getFirst(),f.ocr.mapper);
        var input = new FileParseVerifiedDebugSource.ReplayInput(900L,51L,List.of(100L),childPlan);
        var root = new FileParseVerifiedDebugSource.Root(original.selection(),50L,rootPlan,0,1,List.of(input));
        var manifest = source.canonicalManifest(); ((tools.jackson.databind.node.ObjectNode)manifest).set("roots",f.ocr.mapper.valueToTree(List.of(root)));
        var frozen = new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),source.artifacts(),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var base = f.target("New",f.map());
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",List.of(policy)))));
        var result = f.engine.evaluate(f.planner.prepare(frozen,target,source.mode(),null),frozen,id -> f.ocr.contents.get("snapshot"));
        assertThat(result.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("2500");
        assertThat(result.candidates().getFirst().evidence().get(0).path("producerUnitId").asText()).isEqualTo("51");
        assertThat(f.ocr.requests).hasSize(1);
    }
    @Test void structuredSnapshotFromVerifiedRepairRetainsItsActualProducer() {
        var f = new Fixture();
        var source = f.snapshot(FileParseArtifactRole.EXTRACTED_JSON,"builtin.native-extract",f.ocr.mapper.readTree("{\"fields\":{\"amount\":\"2500\"}}"));
        var original = source.roots().getFirst();
        var policy = Map.<String,Object>of("code","native", "processorCode","builtin.native-extract", "processorVersion","1",
                "parameters",Map.of(),"quality",Map.of("requiredPaths",List.of("/fields/amount")));
        var rootPlan = new FileParseUnitPlan("root",41L,List.of(100L),31L,"handler","document.strategy-extract","1",Map.of("strategies",List.of(policy)),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var childPlan = new FileParseUnitPlan("repair-native",41L,List.of(100L),31L,"handler","builtin.native-extract","1",Map.of(),"a".repeat(64),"root",FileParseUnitKind.REPAIR,
                new io.saasforge.fileparsing.core.flow.FileParseRepairSource(0,1,"b".repeat(64)));
        var input = new FileParseVerifiedDebugSource.ReplayInput(900L,51L,List.of(100L),childPlan);
        var root = new FileParseVerifiedDebugSource.Root(original.selection(),50L,rootPlan,0,1,List.of(input));
        var manifest = source.canonicalManifest(); ((tools.jackson.databind.node.ObjectNode)manifest).set("roots",f.ocr.mapper.valueToTree(List.of(root)));
        var frozen = new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),source.artifacts(),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var base = f.target("New",f.map());
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",List.of(policy)))));
        var result = f.engine.evaluate(f.planner.prepare(frozen,target,source.mode(),null),frozen,id -> f.ocr.contents.get("snapshot"));
        assertThat(result.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("2500");
        assertThat(result.candidates().getFirst().evidence().get(0).path("producerUnitId").asText()).isEqualTo("51");
        assertThat(f.ocr.requests).hasSize(1);
    }
    @Test void mixedSavedDelegatesSelectTheirActualInputsAndDoNotFeedStructuredJsonIntoOcr() {
        var f = new Fixture();
        var source = f.snapshot(FileParseArtifactRole.EXTRACTED_JSON,"builtin.native-extract",f.ocr.mapper.readTree("{\"fields\":{\"amount\":\"2500\"}}"));
        var original = source.roots().getFirst();
        var policy = Map.<String,Object>of("code","native", "processorCode","builtin.native-extract", "processorVersion","1",
                "parameters",Map.of(),"quality",Map.of("requiredPaths",List.of("/fields/amount")));
        var policies = List.of(Map.<String,Object>of("code","ocr","processorCode","document.ocr-extract","processorVersion","1",
                "parameters",Map.of(),"quality",Map.of("requiredPaths",List.of("/fields/not-present"))),policy);
        var rootPlan = new FileParseUnitPlan("root",41L,List.of(100L),31L,"handler","document.strategy-extract","1",Map.of("strategies",policies),"a".repeat(64),null,FileParseUnitKind.ROOT,null);
        var childPlan = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.childPlan(rootPlan,
                io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parseFrozenRoot(rootPlan,f.ocr.mapper).getLast(),f.ocr.mapper);
        var input = new FileParseVerifiedDebugSource.ReplayInput(900L,51L,List.of(100L),childPlan);
        var root = new FileParseVerifiedDebugSource.Root(original.selection(),50L,rootPlan,0,1,List.of(new FileParseVerifiedDebugSource.ReplayInput(f.raw.artifactId(),50L,List.of(100L)),input));
        var manifest = source.canonicalManifest(); ((tools.jackson.databind.node.ObjectNode)manifest).set("roots",f.ocr.mapper.valueToTree(List.of(root)));
        var frozen = new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),java.util.stream.Stream.concat(source.artifacts().stream(),java.util.stream.Stream.of(f.raw)).toList(),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var base = f.target("New",f.map());
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",policies))));
        var result = f.engine.evaluate(f.planner.prepare(frozen,target,source.mode(),null),frozen,id -> f.ocr.contents.get(id.equals(900L)?"snapshot":f.raw.fileCode()));
        assertThat(result.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("2500");
        assertThat(result.candidates().getFirst().evidence().get(0).path("producerUnitId").asText()).isEqualTo("51");
        assertThat(f.ocr.requests).hasSize(1);
    }
    @Test void strategyOnlyContinuesDeclaredContentFailureAndPreservesRejectedEvidence() {
        for (boolean declared : List.of(false,true)) {
            var f = new Fixture();
            var base = f.target("New",f.map());
            var first = new java.util.LinkedHashMap<String,Object>();
            first.put("code","missing"); first.put("processorCode","document.layout-extract"); first.put("processorVersion","2");
            first.put("parameters",f.target("Absent",List.of()).definition().stages().getFirst().safeParameters());
            first.put("quality",Map.of("minimumFieldCount",1));
            if (declared) first.put("onContentFailure",List.of("FIELD_MISSING"));
            var second = Map.<String,Object>of("code","present","processorCode","document.layout-extract","processorVersion","2",
                    "parameters",base.definition().stages().getFirst().safeParameters(),"quality",Map.of("minimumFieldCount",1));
            var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                    new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",List.of(first,second)))));
            var result = f.engine.evaluate(f.planner.prepare(f.source,target,FileParseDebugRecords.Mode.RULE_REPLAY,null),f.source,id -> f.ocr.contents.get(f.raw.fileCode()));
            if (declared) {
                assertThat(result.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25");
                assertThat(result.issues()).anyMatch(i -> i.code().equals("STRATEGY_CONTENT_FALLBACK") && !i.blocking());
            } else {
                assertThat(result.candidates()).isEmpty();
                assertThat(result.issues()).anyMatch(io.saasforge.fileparsing.core.debug.FileParseDebugOutcome.Issue::blocking);
            }
            assertThat(f.ocr.requests).hasSize(1);
        }
    }
    @Test void actualRegisteredNormalStrategyChildRawCanBeReplayedWithoutChangingNormalFacts() {
        var f = new Fixture();
        var normal = new io.saasforge.fileparsing.core.quality.QualityStrategyFixture();
        normal.workspaceWriter = f.ocr.writer;
        normal.delegates.add(new DocumentLayoutExtractProcessor(f.ocr.ocr(),new io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine(),f.ocr.mapper));
        var policies = List.<Map<String,Object>>of(Map.of("code","normal","processorCode","document.layout-extract","processorVersion","2",
                "parameters",f.target("Old",List.of()).definition().stages().getFirst().safeParameters(),"quality",Map.of("requiredPaths",List.of("/fields/amount"))));
        var context = normal.context(1L,policies);
        var result = normal.registry.require("document.strategy-extract","1",io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).execute(context);
        assertThat(io.saasforge.fileparsing.core.quality.ExtractionStrategyResults.candidate(f.ocr.mapper.valueToTree(result.safePayload()),21L).at("/fields/amount").asText()).isEqualTo("12.50");
        var completed = normal.finish(1L,result);
        var child = normal.units.findAttempts(completed.scope(),"root-1").getFirst();
        var raw = f.ocr.artifacts.stream().filter(a -> a.requestId().equals(9L) && a.artifactRole()==FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
        var rootSelection = new FileParseDebugSourceSelection.Root(21L,"root-1",List.of(101L),List.of(raw.artifactId()));
        var root = new FileParseVerifiedDebugSource.Root(rootSelection,completed.unitId(),completed.plan(),completed.generation(),completed.attempt(),
                List.of(new FileParseVerifiedDebugSource.ReplayInput(raw.artifactId(),child.unitId(),List.of(101L),child.plan())));
        var selection = new FileParseDebugSourceSelection(9L,List.of(rootSelection));
        var manifest = f.ocr.mapper.valueToTree(Map.of("roots",List.of(root),"preprocess",List.of(),"media",List.of(),"selection",selection,"dependencies",List.of()));
        var source = new FileParseVerifiedDebugSource(f.source.scope(),selection,FileParseDebugRecords.Mode.RULE_REPLAY,"COMPLETE_SELECTED_ROOTS",f.source.retentionImpact(),
                List.of(normal.artifacts.getFirst(),raw),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var before = f.ocr.mapper.valueToTree(List.of(normal.units.values.values(),f.ocr.artifacts,f.ocr.relations));
        int calls = f.ocr.requests.size(); int writes = f.ocr.stored.size();
        var base = f.target("New",f.map());
        var policy = Map.<String,Object>of("code","new","processorCode","document.layout-extract","processorVersion","2",
                "parameters",base.definition().stages().getFirst().safeParameters(),"quality",Map.of("requiredPaths",List.of("/fields/amount")));
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                new StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","route",1,false,Map.of("strategies",List.of(policy)))));
        var replay = f.engine.evaluate(f.planner.prepare(source,target,source.mode(),null),source,id -> f.ocr.contents.get(raw.fileCode()));
        assertThat(replay.candidates().getFirst().value().path("amount").decimalValue()).isEqualByComparingTo("25");
        assertThat(f.ocr.requests).hasSize(calls); assertThat(f.ocr.stored).hasSize(writes);
        assertThat((JsonNode) f.ocr.mapper.valueToTree(List.of(normal.units.values.values(),f.ocr.artifacts,f.ocr.relations))).isEqualTo(before);
    }
    @Test void inputOnlyComparePlanKeepsRealInputReferencesWithoutInventedGroupOrUnit() {
        var f = new Fixture();
        var selection = new FileParseDebugSourceSelection(301L,List.of(new FileParseDebugSourceSelection.Root(null,null,List.of(100L),List.of())));
        var root = new FileParseVerifiedDebugSource.Root(selection.roots().getFirst(),null,null,0,0,List.of());
        var manifest = f.ocr.mapper.valueToTree(Map.of("roots",List.of(root),"preprocess",List.of(),"media",List.of(),"selection",selection,"dependencies",List.of()));
        var source = new FileParseVerifiedDebugSource(f.source.scope(),selection,FileParseDebugRecords.Mode.PARSE_COMPARE,"PARTIAL_DEBUG",f.source.retentionImpact(),
                List.of(f.source.artifacts().getFirst()),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        var base = f.target("New",List.of());
        var target = new FileParseDebugTarget(base.kind(),base.profileId(),base.versionId(),base.rowVersion(),base.authorId(),base.originalContentHash(),base.definition().withStage(0,
                new StageDefinition(FileParseStageCode.EXTRACT,"builtin.native-extract","1","route",1,false,Map.of())));
        var deps = io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.providerFree(new io.saasforge.fileparsing.config.FileParsingProperties().getAi());
        var proof = deps.freeze(source.scope(),target,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
        var plan = f.planner.prepare(source,target,FileParseDebugRecords.Mode.PARSE_COMPARE,proof);
        assertThat(plan.roots().getFirst().sourceUnitId()).isNull();
        assertThat(plan.roots().getFirst().sourceGroupId()).isNull();
        assertThat(plan.roots().getFirst().calls().getFirst().inputArtifactIds()).containsExactly(100L);
    }
    private static final class Fixture {
        final OcrParsingTestFixture ocr = new OcrParsingTestFixture();
        final FileParseProjectionTransformRegistry transforms = FileParseProjectionTransformRegistry.builtins(ocr.mapper);
        final FileParseDebugTechnicalPlanner planner = new FileParseDebugTechnicalPlanner(transforms,new FileParsePreprocessRegistry(List.of()),OcrExecutionProfileRegistry.empty(),ocr.mapper);
        final FileParseRuleReplayEngine engine = new FileParseRuleReplayEngine(transforms,ocr.mapper);
        final io.saasforge.fileparsing.core.workspace.FileParseArtifact raw;
        final FileParseVerifiedDebugSource source;
        final int writes, artifacts, relations;
        Fixture() {
            String[] texts = {"Old","12.50","New","25.00"};
            var blocks = new java.util.ArrayList<OcrLayout.Block>();
            for (int i=0;i<4;i++) blocks.add(new OcrLayout.Block("b"+i,OcrLayout.BlockKind.TEXT,texts[i],.99,
                    OcrGeometry.polygon(OcrGeometry.rectangle(i%2==0?10:40,i<2?10:50,20,10),OcrLayout.Frame.INPUT_IMAGE,100,100),i,"/native/"+i));
            ocr.layout = new OcrLayout(1,"test",List.of(new OcrLayout.Page("p",100,100,null,blocks,List.of(),List.of())));
            ocr.nativeEvidencePayload = ocr.mapper.writeValueAsString(Map.of("native",texts));
            ocr.ocr().execute(ocr.context(FileParseStageCode.EXTRACT,Map.of()));
            raw = ocr.artifacts.stream().filter(a -> a.artifactRole()==FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
            writes=ocr.stored.size(); artifacts=ocr.artifacts.size(); relations=ocr.relations.size();
            var selected = new FileParseDebugSourceSelection.Root(41L,"root",List.of(100L),List.of(raw.artifactId()));
            var selection = new FileParseDebugSourceSelection(301L,List.of(selected));
            var scope = new FileParseDebugRecords.Scope(7L,1L);
            var root = new FileParseVerifiedDebugSource.Root(selected,50L,new FileParseUnitPlan("root",41L,List.of(100L),31L,"handler",
                    "document.ocr-extract","1",Map.of(),"a".repeat(64),null,FileParseUnitKind.ROOT,null),0,1,
                    List.of(new FileParseVerifiedDebugSource.ReplayInput(raw.artifactId(),50L,List.of(100L))));
            var media=ocr.artifacts.stream().filter(a -> a.artifactRole()==FileParseArtifactRole.PREPROCESS_PAGE)
                    .map(a -> new FileParseVerifiedDebugSource.Media(a.artifactId(),a.checksumSha256(),a.contentType(),a.width(),a.height(),1)).toList();
            JsonNode manifest = ocr.mapper.valueToTree(Map.of("roots",List.of(root),"preprocess",List.of(),"media",media,"selection",selection,"dependencies",List.of()));
            source = new FileParseVerifiedDebugSource(scope,selection,FileParseDebugRecords.Mode.RULE_REPLAY,"PARTIAL_DEBUG","ORIGINAL_REQUEST_TECHNICAL_RETENTION",
                    ocr.artifacts,List.of(),List.of(root),List.of(),media,List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        }
        FileParseDebugTechnicalPlan plan(String label,List<StageDefinition> tail) { return planner.prepare(source,target(label,tail),FileParseDebugRecords.Mode.RULE_REPLAY,null); }
        io.saasforge.fileparsing.core.debug.FileParseDebugOutcome evaluate(String label,List<StageDefinition> tail) {
            return engine.evaluate(plan(label,tail),source,id -> ocr.contents.get(raw.fileCode()));
        }
        FileParseDebugTarget target(String label,List<StageDefinition> tail) {
            var stages = new java.util.ArrayList<StageDefinition>();
            stages.add(new StageDefinition(FileParseStageCode.EXTRACT,"document.layout-extract","2","route",1,false,
                    Map.of("layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/amount","required",true,"anchor",Map.of("text",label),"direction","RIGHT"))))));
            stages.add(new StageDefinition(FileParseStageCode.NORMALIZE,"builtin.normalize","1","route",1,false,Map.of())); stages.addAll(tail);
            var definition = new FileParseProfileDefinition(1L,"target","Target",1,"handler",new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),1000000,10,1000000),
                    stages,ocr.mapper.readTree("{\"type\":\"object\",\"required\":[\"amount\"],\"properties\":{\"amount\":{\"type\":\"number\"}}}"),
                    new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1));
            return new FileParseDebugTarget(FileParseDebugTarget.Kind.DRAFT_SNAPSHOT,30L,32L,1,9L,CanonicalJson.sha256Hex(definition.toSnapshotJson(ocr.mapper)),transforms.freeze(definition));
        }
        FileParseVerifiedDebugSource snapshot(FileParseArtifactRole role,String processor,JsonNode body) {
            var bytes=ocr.mapper.writeValueAsBytes(body); var hash=io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
            var a=new io.saasforge.fileparsing.core.workspace.FileParseArtifact(900L,7L,1L,301L,90L,701L,role,"snapshot","application/json",bytes.length,hash,
                    null,null,null,null,false,true,Map.of(),"SYSTEM",null,"fixture",OcrParsingTestFixture.NOW);
            ocr.contents.put("snapshot",new io.saasforge.fileparsing.port.FileParseArtifactContent("snapshot","saved.json","application/json",bytes.length,hash,bytes));
            var selected=new FileParseDebugSourceSelection.Root(41L,"root",List.of(100L),List.of(900L));
            var selection=new FileParseDebugSourceSelection(301L,List.of(selected));
            var root=new FileParseVerifiedDebugSource.Root(selected,50L,new FileParseUnitPlan("root",41L,List.of(100L),31L,"handler",processor,"1",Map.of(),"a".repeat(64),null,FileParseUnitKind.ROOT,null),0,1,
                    List.of(new FileParseVerifiedDebugSource.ReplayInput(900L,role==FileParseArtifactRole.NATIVE_TEXT ? null : 50L,List.of(100L))));
            var manifest=ocr.mapper.valueToTree(Map.of("roots",List.of(root),"preprocess",List.of(),"media",List.of(),"selection",selection,"dependencies",List.of()));
            return new FileParseVerifiedDebugSource(source.scope(),selection,source.mode(),source.completeness(),source.retentionImpact(),
                    List.of(ocr.artifacts.getFirst(),a),List.of(),List.of(root),List.of(),List.of(),List.of(),manifest,CanonicalJson.sha256Hex(manifest));
        }
        List<StageDefinition> map() { return List.of(new StageDefinition(FileParseStageCode.MAP,"builtin.map","1","route",1,false,
                Map.of("rules",Map.of("version","v1","fields",List.of(Map.of("id","amount","source","/fields/amount","target","/amount","type","decimal","required",true)))))); }
    }
}
