package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PendingMappingTransformationTest {
    private static final String PENDING = "_fileParsePendingQuality";
    private final JsonMapper mapper = new JsonMapper();
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
    private final FileParseWorkspaceWriter writer = mock(FileParseWorkspaceWriter.class);
    private final FileParseProfileVersion profile = mock(FileParseProfileVersion.class);
    private final FileParseProfileVersion otherProfile = mock(FileParseProfileVersion.class);
    private final List<FileParseIssueWrite> writes = new ArrayList<>();

    @Test
    void retainsRawDeferredScalarAndActualRootDigestWithoutOrdinaryIssueOrFakeValue() {
        setup(true);
        var root = root("one", 21L, "O0"); when(units.findByRequest(any())).thenReturn(List.of(root));
        var payload = new LinkedHashMap<>(input(List.of(root)));
        payload.put("sourceResultDigest", "f".repeat(64));
        var result = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, payload));
        var json = mapper.valueToTree(result.safePayload());
        assertThat(json.at("/mappedUnitCandidates/0/candidate").isEmpty()).isTrue();
        assertThat(result.issues()).isEmpty(); assertThat(writes).isEmpty();
        assertThat(json.path(PENDING)).hasSize(1);
        var pending = json.path(PENDING).get(0);
        assertThat(pending.path("groupId").stringValue()).isEqualTo("21");
        assertThat(pending.path("unitCode").stringValue()).isEqualTo("one");
        assertThat(pending.path("sourceResultDigest").stringValue()).isEqualTo(root.resultDigest());
        assertThat(pending.at("/problem/path").stringValue()).isEqualTo("/amount");
        assertThat(pending.at("/problem/blocking").booleanValue()).isFalse();
        assertThat(pending.at("/problem/repair/sourcePointer").stringValue()).isEqualTo("/raw");
        assertThat(pending.at("/problem/repair/value").stringValue()).isEqualTo("O0");
        assertThat(pending.at("/problem/repair/ruleId").stringValue()).isEqualTo("amount");
    }

    @Test
    void configuredMapKeepsCanonicalPendingGroupIdentityForTheFollowingStage() {
        setup(true);var root=root("one",21L,"O0");when(units.findByRequest(any())).thenReturn(List.of(root));
        try(var installed=new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            var parameters=profile.stageConfig().getFirst().safeParameters();
            var graph=installed.stage(FileParseStageCode.MAP,parameters,11L,"actual");
            when(profile.appId()).thenReturn(11L);when(profile.stageConfig()).thenReturn(List.of(graph,installed.stage(FileParseStageCode.AGGREGATE,Map.of("rules",Map.of("version","1","arrayPolicy","APPEND","collectAt","/items")),11L,"actual")));
            io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort flows=(context,input)->{
                var frame=mapper.createObjectNode();
                frame.set("source",mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("one"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64))))));
                frame.set("candidates",mapper.valueToTree(input.candidates()));frame.set("retainedProblems",mapper.valueToTree(input.retainedProblems()));
                frame.set("transformations",mapper.valueToTree(input.traces()));frame.set("executions",mapper.valueToTree(input.executions()));
                var sources=frame.putArray("problemSources");
                for(int index=0;index<input.pending().size();index++)sources.addObject().put("problemIndex",index).put("problemDigest",CanonicalJson.sha256Hex(mapper.valueToTree(input.pending().get(index).problem()))).put("rootCode",input.pending().get(index).unitCode());
                Map<String,Object> config=mapper.convertValue(mapper.valueToTree(input.stage().safeParameters().get("flow")).at("/body/parameters"),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
                var result=installed.tools.require("projection."+context.stageCode().name().toLowerCase(java.util.Locale.ROOT),"1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),config,List.of()),new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
                return new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"),mapper.createObjectNode().put("controlledAlgorithmOnly",true));
            };
            var processor=new FileParseTransformationProcessor("builtin.map","1",installed.transforms,(scope,group,fallback)->profile,units,mapper,()->flows);
            var mapped=processor.execute(context(FileParseStageCode.MAP,input(List.of(root))));
            assertThat(mapper.valueToTree(mapped.safePayload()).at("/"+PENDING+"/0/groupId").isString()).isTrue();
            var aggregate=new FileParseTransformationProcessor("builtin.aggregate","1",installed.transforms,(scope,group,fallback)->profile,units,mapper,()->flows);
            assertThat(mapper.valueToTree(aggregate.execute(context(FileParseStageCode.AGGREGATE,mapped.safePayload())).safePayload()).path(PENDING)).hasSize(1);
            assertThat(writes).isEmpty();
        }
    }

    @Test
    void aFailedLaterPureRootDoesNotPublishProvisionalIssuesFromAnEarlierRoot() {
        setup(false);
        var builtin=new io.saasforge.fileparsing.core.transform.BuiltinFileParseProjectionTransform(FileParseStageCode.MAP,mapper);
        var plugin=new io.saasforge.fileparsing.port.FileParseProjectionTransform() {
            public io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor descriptor() {
                var original=builtin.descriptor();return new io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor("test.atomic-map","1",
                    io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(getClass()),FileParseStageCode.MAP,original.parameterSchema(),original.limits());
            }
            public FileParseTransformEngine.Result execute(io.saasforge.fileparsing.core.transform.FileParseProjectionInput input) {
                if(input.candidates().getFirst().rootCode().equals("two"))throw new IllegalStateException("CONTROLLED_LATER_ROOT_FAILURE");
                return builtin.execute(input);
            }
        };
        var registry=new FileParseProjectionTransformRegistry(List.of(plugin),mapper);
        var parameters=profile.stageConfig().getFirst().safeParameters();
        var stage=registry.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP,"test.atomic-map","1","local",1,false,parameters));
        when(profile.stageConfig()).thenReturn(List.of(stage));
        var first=root("one",21L,"O0");var base=root("two",21L,"10");
        var second=new FileParseUnitSnapshot(72L,base.scope(),base.plan(),base.state(),base.generation(),base.attempt(),null,base.result(),base.resultDigest(),List.of(),null,false);
        when(units.findByRequest(any())).thenReturn(List.of(first,second));
        var processor=new FileParseTransformationProcessor("test.atomic-map","1",registry,(scope,group,fallback)->profile,units,mapper);
        assertThatThrownBy(()->processor.execute(context(FileParseStageCode.MAP,input(List.of(first,second))))).hasMessage("CONTROLLED_LATER_ROOT_FAILURE");
        assertThat(writes).isEmpty();
    }

    @Test
    void unitlessPendingConversionRejectsRatherThanPersistingAWarning() {
        setup(true); when(units.findByRequest(any())).thenReturn(List.of());
        assertThatThrownBy(() -> processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP,
                Map.of("extractedCandidate", Map.of("raw", "O0")))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("root");
        assertThat(writes).isEmpty();
    }

    @Test
    void ordinaryInvalidConversionRemainsAPersistedBlockingIssue() {
        setup(false);
        var root = root("one", 21L, "O0"); when(units.findByRequest(any())).thenReturn(List.of(root));
        var result = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, input(List.of(root))));
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("FILE_PARSE_TRANSFORM_MAPPING_INVALID_VALUE");
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
        });
        assertThat(mapper.valueToTree(result.safePayload()).path(PENDING).size()).isZero();
    }

    @Test
    void rejectsCorruptedDigestOrNonRootSourcesForPendingEvidence() {
        setup(true); var root = root("one", 21L, "O0");
        var child = new FileParseUnitPlan("one", 21L, List.of(101L), 31L, "handler", "ocr", "1", Map.of(),
                "input", "parent", FileParseUnitKind.STRATEGY, null);
        for (var snapshot : List.of(new FileParseUnitSnapshot(root.unitId(), root.scope(), root.plan(), root.state(),
                root.generation(), root.attempt(), null, root.result(), "f".repeat(64), List.of(), null, false),
                new FileParseUnitSnapshot(root.unitId(), root.scope(), child, root.state(), root.generation(), 0,
                        null, root.result(), root.resultDigest(), List.of(), null, false))) {
            when(units.findByRequest(any())).thenReturn(List.of(snapshot));
            assertThatThrownBy(() -> processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, input(List.of(root)))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(writes).isEmpty();
    }

    @Test
    void preservesOtherUnitsAndReplacesOnlyTheCurrentMapFindingsDeterministically() {
        setup(true); var one = root("one", 21L, "O0"); var two = root("two", 22L, "other");
        when(units.findByRequest(any())).thenReturn(List.of(one, two));
        var prior = pending(two);
        var payload = new LinkedHashMap<>(input(List.of(one, two))); payload.put(PENDING, List.of(prior));
        var first = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, payload));
        var secondPayload = new LinkedHashMap<>(payload); secondPayload.put(PENDING, first.safePayload().get(PENDING));
        var second = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, secondPayload));
        assertThat(mapper.valueToTree(second.safePayload()).path(PENDING)).isEqualTo(mapper.valueToTree(first.safePayload()).path(PENDING));
        assertThat(mapper.valueToTree(second.safePayload()).path(PENDING)).hasSize(2).contains(mapper.valueToTree(prior));
        for (var stage : List.of(FileParseStageCode.CLEAN, FileParseStageCode.AGGREGATE)) {
            var result = processor(stage).execute(context(stage, second.safePayload()));
            assertThat(mapper.valueToTree(result.safePayload()).path(PENDING)).isEqualTo(mapper.valueToTree(first.safePayload()).path(PENDING));
        }
        var valid = root("one", 21L, "12");
        when(units.findByRequest(any())).thenReturn(List.of(valid, two));
        var recompute = new LinkedHashMap<>(input(List.of(valid, two))); recompute.put(PENDING, List.of(pending(valid), prior));
        var cleared = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, recompute));
        assertThat(mapper.valueToTree(cleared.safePayload()).path(PENDING)).containsExactly(mapper.valueToTree(prior));
    }

    @Test
    void refusesForgedOrUnboundedPriorRootReferencesInsteadOfPreservingThemAsEvidence() {
        setup(true); var root = root("one", 21L, "O0"); when(units.findByRequest(any())).thenReturn(List.of(root));
        for (String key : List.of("unitCode", "groupId", "sourceResultDigest")) {
            var forged = new LinkedHashMap<>(pending(root)); forged.put(key, key.equals("sourceResultDigest") ? "f".repeat(64) : "999");
            var payload = new LinkedHashMap<>(input(List.of(root))); payload.put(PENDING, List.of(forged));
            assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, payload)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var payload = new LinkedHashMap<>(input(List.of(root))); payload.put(PENDING, java.util.Collections.nCopies(1025, pending(root)));
        assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, payload))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMalformedPriorPendingEvenWhenItsRootReferenceResolves() {
        setup(true); var root = root("123", 21L, "O0"); when(units.findByRequest(any())).thenReturn(List.of(root));
        var numericCode = mapper.<tools.jackson.databind.node.ObjectNode>valueToTree(pending(root));
        numericCode.put("unitCode", 123);
        var missingBlocking = mapper.<tools.jackson.databind.node.ObjectNode>valueToTree(pending(root));
        ((tools.jackson.databind.node.ObjectNode) missingBlocking.path("problem")).remove("blocking");
        for (var finding : List.of(numericCode, missingBlocking)) {
            var payload = new LinkedHashMap<>(input(List.of(root))); payload.put(PENDING, List.of(finding));
            assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, payload)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private void setup(boolean repair) {
        when(profile.profileVersionId()).thenReturn(31L);
        var transforms = FileParseProjectionTransformRegistry.builtins(mapper);
        when(profile.stageConfig()).thenReturn(List.of(transforms.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP,
                "builtin.map", "1", "local", 1, false, Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("id", "amount", "source", "/raw", "target", "/amount", "type", "decimal", "default", "99", "repairOnInvalid", repair)))))),
                transforms.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN,"builtin.clean","1","local",1,false,Map.of())),
                transforms.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.AGGREGATE,"builtin.aggregate","1","local",1,false,Map.of()))));
        when(otherProfile.stageConfig()).thenReturn(List.of(transforms.freeze(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.MAP,"builtin.map","1","local",1,false,Map.of()))));
        when(writer.addIssue(any())).thenAnswer(call -> {
            FileParseIssueWrite write = call.getArgument(0); writes.add(write);
            return new FileParseIssue((long) writes.size(), write.tenantId(), write.sourceAppId(), write.requestId(), write.stageReceiptId(),
                    write.groupId(), null, null, write.issueCode(), write.severity(), write.severity() == FileParseIssueSeverity.BLOCKING,
                    write.retryable(), write.safeMessage(), write.privateDetailRef(), write.actorType(), write.actorId(), write.actorRef(), Instant.EPOCH);
        });
    }
    private FileParseTransformationProcessor processor(FileParseStageCode stage) {
        return new FileParseTransformationProcessor(stage, new FileParseTransformEngine(mapper),
                (scope, group, fallback) -> Long.valueOf(22L).equals(group) ? otherProfile : profile, units, mapper);
    }
    private FileParseProcessorContext context(FileParseStageCode stage, Map<String, Object> inputs) {
        var request = mock(FileParseRequestSnapshot.class); when(request.profileVersionId()).thenReturn(30L);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
        return new FileParseProcessorContext(7L, 11L, 9L, stage, inputs, Map.of(), workspace, writer, 41L);
    }
    private Map<String, Object> input(List<FileParseUnitSnapshot> roots) {
        return Map.of("extractedUnitCandidates", roots.stream().map(root -> Map.of("unitCode", root.plan().unitCode(),
                "groupId", root.plan().groupId().toString(), "candidate", root.result().path("extractedCandidate"))).toList());
    }
    private Map<String, Object> pending(FileParseUnitSnapshot root) {
        return Map.of("groupId", root.plan().groupId().toString(), "unitCode", root.plan().unitCode(), "sourceResultDigest", root.resultDigest(),
                "problem", mapper.valueToTree(new FileParseTransformEngine.Problem("MAPPING_REPAIR_REQUIRED", "/amount", "pending", false,
                        new FileParseTransformEngine.DeferredConversion("/raw", root.result().at("/extractedCandidate/raw"), "amount"))));
    }
    private FileParseUnitSnapshot root(String code, Long group, String raw) {
        var plan = new FileParseUnitPlan(code, group, List.of(101L), 31L, "handler", "ocr", "1", Map.of(), "input", null, FileParseUnitKind.ROOT, null);
        JsonNode result = mapper.valueToTree(Map.of("extractedCandidate", Map.of("raw", raw)));
        return new FileParseUnitSnapshot(group, new FileParseExecutionScope(7L, 11L, 9L), plan, FileParseUnitSnapshot.State.SUCCEEDED,
                1L, 1, null, result, CanonicalJson.sha256Hex(result), List.of(), null, false);
    }
}
