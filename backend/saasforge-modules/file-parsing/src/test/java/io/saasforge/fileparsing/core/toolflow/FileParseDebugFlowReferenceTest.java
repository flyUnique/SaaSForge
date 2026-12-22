package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugFlowReferenceTest {
    private static final JsonMapper JSON=new JsonMapper();
    private static final String HASH="a".repeat(64);
    @Test void debugTechnicalFileReferenceHasItsOwnIdentityAndCannotMasqueradeAsProductionArtifact() {
        var schema=new FileParseFlowPortSchema(FileParseToolSchemas.artifact());
        var debug=JSON.createObjectNode().put("debugTechnicalFileId","100").put("checksumSha256",HASH);
        schema.validateValue(debug);
        assertThatThrownBy(() -> schema.validateValue(debug.deepCopy().put("artifactId","200"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> schema.validateValue(JSON.createObjectNode().put("checksumSha256",HASH))).isInstanceOf(IllegalArgumentException.class);
        schema.validateValue(JSON.createObjectNode().put("artifactId","200").put("checksumSha256",HASH));
        assertThat(schema.accepts(new FileParseFlowPortSchema(FileParseToolSchemas.artifact()))).isTrue();
    }
    @Test void debugTargetNamesActualRunCaseSideAndSnapshotRatherThanAnInventedGroupOrPublication() {
        var schema=new FileParseFlowPortSchema(FileParseExtractionToolSchemas.target());
        var target=JSON.createObjectNode().put("debugRunId","100").put("runCaseId","101").put("side","CANDIDATE")
                .put("rootCode","root-a").put("targetDigest",HASH);
        schema.validateValue(target);
        assertThatThrownBy(() -> schema.validateValue(target.deepCopy().put("profileVersionId","31"))).isInstanceOf(IllegalArgumentException.class);
        schema.validateValue(JSON.createObjectNode().put("groupId","21").put("profileVersionId","31").put("rootCode","root-a"));
    }
    @Test void supervisionCountsRealFlowSlotsIndependentlyOfOneGraphsStaticNodeLimit() {
        var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L);
        var flowScope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,10L);
        var refs=java.util.stream.LongStream.range(1,258).mapToObj(id -> new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(flowScope,id)).toList();
        var supervision=new io.saasforge.fileparsing.port.FileParseDebugRepository.DebugFlowSupervision(scope,800L,802L,0,1,1,
                java.time.Instant.parse("2026-10-31T02:00:00Z"),refs);
        assertThat(supervision.flowRefs()).hasSize(257);
    }

    @Test void formalForeachCollectionIsAcceptedByTheClosedStandaloneOrFormalCollectorInput() {
        var fields=new java.util.LinkedHashMap<String,FileParseFlowPortSchema>();
        fields.put("itemKey",FileParseFlowPortSchema.boundedString(1,256,null));fields.put("order",FileParseFlowPortSchema.boundedInteger(0,9999));
        fields.put("outcome",FileParseFlowPortSchema.boundedString(1,12,null));fields.put("value",new FileParseFlowPortSchema(FileParseExtractionToolSchemas.result()));
        fields.put("errorRef",FileParseFlowPortSchema.boundedString(1,27,null));
        var row=FileParseFlowPortSchema.object(fields,java.util.Set.of("itemKey","order","outcome","value"));
        var actual=FileParseFlowPortSchema.object(java.util.Map.of("collectionDigest",FileParseFlowPortSchema.boundedString(64,64,"^[a-f0-9]{64}$"),
                "items",FileParseFlowPortSchema.array(row,3,"OUTCOME_COLLECTION")),java.util.Set.of("collectionDigest","items"));
        var consumer=new FileParseFlowPortSchema(FileParseExtractionToolSchemas.collection());
        assertThat(consumer.accepts(actual)).isTrue();
        var forged=FileParseFlowPortSchema.object(java.util.Map.of("collectionDigest",FileParseFlowPortSchema.boundedString(64,64,"^[a-f0-9]{64}$"),
                "items",FileParseFlowPortSchema.array(row,3,"OUTCOME_COLLECTION"),"unexpected",FileParseFlowPortSchema.scalar("string")),java.util.Set.of("collectionDigest","items","unexpected"));
        assertThat(consumer.accepts(forged)).isFalse();
    }
    @Test void closedUnionAcceptsOnlyFullyAssignableProducerBranches() {
        var a=FileParseToolSchemas.object(java.util.Map.of("a",FileParseToolSchemas.string(20)),java.util.Set.of("a"));
        var b=FileParseToolSchemas.object(java.util.Map.of("b",FileParseToolSchemas.string(20)),java.util.Set.of("b"));
        var c=FileParseToolSchemas.object(java.util.Map.of("c",FileParseToolSchemas.string(20)),java.util.Set.of("c"));
        var target=new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,b)));
        assertThat(target.accepts(new FileParseFlowPortSchema(a))).isTrue();
        assertThat(target.accepts(new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,b))))).isTrue();
        assertThat(target.accepts(new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,c))))).isFalse();
        assertThat(target.accepts(new FileParseFlowPortSchema(FileParseToolSchemas.object(java.util.Map.of("a",FileParseToolSchemas.string(20)),java.util.Set.of())))).isFalse();
        assertThat(target.accepts(new FileParseFlowPortSchema(FileParseToolSchemas.object(java.util.Map.of("a",FileParseToolSchemas.string(20),"b",FileParseToolSchemas.string(20)),java.util.Set.of("a","b"))))).isFalse();
    }
    @Test void overlappingConsumerBranchesCannotAcceptAProducerThatCanEmitTheirIntersection() {
        var properties=java.util.Map.<String,tools.jackson.databind.JsonNode>of("a",FileParseToolSchemas.string(20),"b",FileParseToolSchemas.string(20));
        var a=FileParseToolSchemas.object(properties,java.util.Set.of("a"));
        var b=FileParseToolSchemas.object(properties,java.util.Set.of("b"));
        var target=new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,b)));
        var producer=new FileParseFlowPortSchema(a);var overlap=JSON.readTree("{\"a\":\"ok\",\"b\":\"also-ok\"}");
        producer.validateValue(overlap);assertThatThrownBy(()->target.validateValue(overlap)).isInstanceOf(IllegalArgumentException.class);
        assertThat(target.accepts(producer)).isFalse();
        var c=FileParseToolSchemas.object(java.util.Map.of("c",FileParseToolSchemas.string(20)),java.util.Set.of("c"));
        var widerTarget=new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,b,c)));
        var unionProducer=new FileParseFlowPortSchema(FileParseToolSchemas.alternatives("JSON",java.util.List.of(a,c)));
        assertThat(widerTarget.accepts(unionProducer)).isFalse();
    }
}
