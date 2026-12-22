package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowDataContractDerivation.Kind;
import io.saasforge.workflow.core.graph.WorkflowDataContractSnapshot.VersionInput;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Catalog;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataContractSnapshotTest {
    private static final String AUTHOR = "sha256:" + "a".repeat(64);
    private static final String OTHER = "sha256:" + "b".repeat(64);
    private static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);

    @Test
    void realStartSnapshotComputesTheIndependentEightKeyVersionBeforeCreatingItsSchema() throws Exception {
        var attestation = attest(List.of());
        String proposal = sha("{\"fields\":[],\"mode\":\"EMPTY\",\"schemaVersion\":1}");
        String factJson = "{\"attestationVersion\":\"START_INPUT_V1\",\"kind\":\"CALLER_INPUT\",\"nodeKey\":\"start\",\"proposalDigest\":\""
                + proposal + "\"}";
        String factId = sha(factJson);
        String expected = "{\"authoringDigest\":\"" + AUTHOR + "\",\"contractKey\":\"in:5:start\","
                + "\"derivation\":{\"directMappingSemantics\":null,\"inputContractIds\":[],\"kind\":\"START\","
                + "\"mappingEdgeKey\":null,\"sourceFactIds\":[\"" + factId + "\"]},\"derivationVersion\":\"WORKFLOW_DATAFLOW_V1\","
                + "\"limits\":{\"maxBytes\":32768,\"maxDepth\":8,\"maxEntries\":512,\"maxNumberChars\":128,\"maxStringBytes\":4096},"
                + "\"originFacts\":{\"producerBindings\":{},\"reducerBindings\":{},\"sourceFacts\":{\"" + factId + "\":" + factJson + "}},"
                + "\"projection\":[],\"shape\":{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{},"
                + "\"protection\":{\"classification\":\"NORMAL\",\"exposable\":true,\"writable\":true},\"sourceFactIds\":[\"" + factId + "\"]}}";
        VersionInput input = input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(),
                new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(factId), null), null);
        assertThat(HASHER.canonicalJsonBytes(input.canonicalValue())).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
        WorkflowDataContractSnapshot snapshot = new WorkflowDataContractSnapshot(input, HASHER);
        assertThat(snapshot.contractVersion()).isEqualTo(sha(expected));
        assertThat(snapshot.schema()).isEqualTo(new WorkflowDataSchema("in:5:start", sha(expected), WorkflowDataClassification.NORMAL, true, List.of()));
        assertThat(snapshot.originFactIds()).containsExactly(factId);
        assertThat(snapshot.shape()).isEqualTo(attestation.shape());
        assertThat(snapshot.versionInput()).isEqualTo(input);
        assertThatThrownBy(() -> input.canonicalValue().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void identicalShapeDifferentDirectSelectorsChangeVersionAndFreezeActualAuthorSemantics() {
        var attestation = attest(List.of(Map.of("path", "x", "type", "NUMBER", "required", true, "nullable", false)));
        var derivation = new WorkflowDataContractDerivation(Kind.MAPPING, List.of("port:6:source:7:success"), List.of(), "edge");
        Map<String, Object> author = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>(Map.of("source", "$.a", "required", true));
        author.put("x", body);
        VersionInput a = input(attestation, "arrival:4:edge", attestation.shape(), WorkflowDataLimits.nativeMaximums(), derivation, author);
        VersionInput b = input(attestation, "arrival:4:edge", attestation.shape(), WorkflowDataLimits.nativeMaximums(), derivation,
                Map.of("x", Map.of("source", "$.b", "required", true)));
        body.put("source", "$.changed"); author.clear();
        assertThat(a.directMappingSemantics()).isEqualTo(Map.of("x", Map.of("source", "$.a", "required", true)));
        assertThat(HASHER.dataContractVersion(a)).isNotEqualTo(HASHER.dataContractVersion(b));
        assertThatThrownBy(() -> a.directMappingSemantics().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> input(attestation, "arrival:4:edge", attestation.shape(), WorkflowDataLimits.nativeMaximums(), derivation, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> input(attestation, "arrival:4:edge", attestation.shape(), WorkflowDataLimits.nativeMaximums(), derivation,
                Map.of("x", Map.of("source", "$.a[0]", "required", true))))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
    }

    @Test
    void shapeProtectionLimitsStableSlotAndAuthorDigestEachAffectTheComputedVersion() {
        var attestation = attest(List.of(Map.of("path", "x", "type", "NUMBER", "required", true, "nullable", false)));
        var derivation = new WorkflowDataContractDerivation(Kind.PASSTHROUGH, List.of("in:5:start"), List.of(), null);
        VersionInput baseline = input(attestation, "exec:5:start", attestation.shape(), WorkflowDataLimits.startInput(), derivation, null);
        List<VersionInput> variants = new ArrayList<>();
        for (Protection protection : List.of(new Protection(WorkflowDataClassification.PERSONAL, true, true),
                new Protection(WorkflowDataClassification.NORMAL, false, true), new Protection(WorkflowDataClassification.NORMAL, true, false))) {
            variants.add(input(attestation, "exec:5:start", new ObjectShape(false, protection, attestation.shape().sourceFactIds(),
                    attestation.shape().properties()), WorkflowDataLimits.startInput(), derivation, null));
        }
        for (WorkflowDataLimits limits : List.of(new WorkflowDataLimits(32767, 8, 512, 4096, 128),
                new WorkflowDataLimits(32768, 7, 512, 4096, 128), new WorkflowDataLimits(32768, 8, 511, 4096, 128),
                new WorkflowDataLimits(32768, 8, 512, 4095, 128), new WorkflowDataLimits(32768, 8, 512, 4096, 127))) {
            variants.add(input(attestation, "exec:5:start", attestation.shape(), limits, derivation, null));
        }
        variants.add(input(attestation, "port:5:start:7:success", attestation.shape(), WorkflowDataLimits.startInput(), derivation, null));
        variants.add(new VersionInput(OTHER, baseline.contractKey(), baseline.shape(), baseline.limits(), baseline.originSources(), derivation, null));
        for (VersionInput variant : variants) assertThat(HASHER.dataContractVersion(variant)).isNotEqualTo(HASHER.dataContractVersion(baseline));
        assertThat(new WorkflowDataContractSnapshot(baseline, HASHER).schema().fields()).containsExactly(
                new WorkflowDataField("x", WorkflowDataType.NUMBER, null, true, false, WorkflowDataClassification.NORMAL, true, true));
        assertThat(((Map<?, ?>) baseline.canonicalValue().get("derivation")).containsKey("directMappingSemantics")).isTrue();
    }

    @Test
    void snapshotRejectsUnknownInheritedOriginsAndCatalogPaddingButKeepsDirectFacts() {
        var attestation = attest(List.of());
        var base = input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(),
                new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(attestation.sourceFactId()), null), null);
        var extra = new WorkflowDataContractSources.Envelope("join", WorkflowDataContractSources.EnvelopeVersion.JOIN_SUMMARY_V1);
        String extraId = WorkflowDataContractSources.factId(extra, HASHER);
        Map<String, WorkflowDataContractSources.Fact> facts = new LinkedHashMap<>(base.originSources().sourceFacts());
        facts.put(extraId, extra);
        Catalog padded = new Catalog(facts, Map.of(), Map.of());
        assertThatThrownBy(() -> new VersionInput(AUTHOR, base.contractKey(), base.shape(), base.limits(), padded, base.derivation(), null))
                .isInstanceOf(IllegalArgumentException.class);
        var direct = new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(attestation.sourceFactId(), extraId), null);
        assertThat(new WorkflowDataContractSnapshot(new VersionInput(AUTHOR, base.contractKey(), base.shape(), base.limits(), padded, direct, null), HASHER)
                .originFactIds()).containsExactlyElementsOf(List.of(attestation.sourceFactId(), extraId).stream().sorted().toList());
        ObjectShape unknown = new ObjectShape(false, NORMAL, List.of(attestation.sourceFactId()), Map.of("hidden:key",
                new Property(true, new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of(OTHER)))));
        assertThatThrownBy(() -> new VersionInput(AUTHOR, base.contractKey(), unknown, base.limits(), base.originSources(), base.derivation(), null))
                .isInstanceOf(IllegalArgumentException.class);
        // Derived neutral containers need not pretend to be provider-owned positions.
        VersionInput neutral = new VersionInput(AUTHOR, base.contractKey(), new ObjectShape(false, NORMAL, List.of(), Map.of()),
                base.limits(), base.originSources(), base.derivation(), null);
        assertThat(neutral.shape().sourceFactIds()).isEmpty();
    }

    @Test
    void derivationsValidateReferencesWithoutRecursivelyHashingPredecessorVersions() {
        List<String> references = new ArrayList<>(List.of("port:1:b:4:done", "in:1:a"));
        var derivation = new WorkflowDataContractDerivation(Kind.LOOP_CARRY, references, List.of(OTHER, AUTHOR), null);
        references.clear();
        assertThat(derivation.inputContractIds()).containsExactly("in:1:a", "port:1:b:4:done");
        assertThat(derivation.sourceFactIds()).containsExactly(AUTHOR, OTHER);
        for (Kind kind : Kind.values()) {
            if (kind == Kind.MAPPING) continue;
            assertThatThrownBy(() -> new WorkflowDataContractDerivation(kind, List.of(), List.of(), "edge"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new WorkflowDataContractDerivation(Kind.MAPPING, List.of(), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataContractDerivation(Kind.START, List.of("in:1:a", "in:1:a"), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(AUTHOR, AUTHOR), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataContractDerivation(Kind.START, List.of(AUTHOR), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        var attestation = attest(List.of());
        assertThatThrownBy(() -> input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(),
                new WorkflowDataContractDerivation(Kind.NO_OUTPUT, List.of(), List.of(), null), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(),
                new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(attestation.sourceFactId()), null),
                Map.of("x", Map.of("source", "$", "required", true))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static VersionInput input(WorkflowStartInputContractAttestor.Attestation attestation, String key, ObjectShape shape,
            WorkflowDataLimits limits, WorkflowDataContractDerivation derivation, Map<String, Object> mapping) {
        return new VersionInput(AUTHOR, key, shape, limits, new Catalog(Map.of(attestation.sourceFactId(),
                new WorkflowDataContractSources.CallerInput(attestation.sourceFact())), Map.of(), Map.of()), derivation, mapping);
    }

    @Test
    void realAttestedSnapshotUsesExactlyTheSameConditionFactoryAsItsComputedSchema() {
        var attestation = attest(List.of(Map.of("path", "ok", "type", "BOOLEAN", "required", true, "nullable", false)));
        var snapshot = new WorkflowDataContractSnapshot(input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(),
                new WorkflowDataContractDerivation(Kind.START, List.of(), List.of(attestation.sourceFactId()), null), null), HASHER);
        var factory = new io.saasforge.workflow.core.condition.WorkflowConditionContextSchemaFactory(HASHER);
        assertThat(factory.create(snapshot)).isEqualTo(factory.create(snapshot.schema()));
        assertThat(factory.create(snapshot).fields()).extracting("path").containsExactly("evaluation.releaseDigest", "evaluation.ruleKey",
                "input.ok", "workflow.flowCode", "workflow.nodeKey", "workflow.version");
    }

    @Test
    void versionInputCanonicalByteLimitIsExactBeforeSnapshotHashing() throws Exception {
        Catalog empty = new Catalog(Map.of(), Map.of(), Map.of());
        ObjectShape shape = new ObjectShape(false, NORMAL, List.of(), Map.of());
        var derivation = new WorkflowDataContractDerivation(Kind.PASSTHROUGH, List.of(), List.of(), null);
        String prefix = "{\"authoringDigest\":\"" + AUTHOR + "\",\"contractKey\":\"in:1048000:";
        String suffix = "\",\"derivation\":{\"directMappingSemantics\":null,\"inputContractIds\":[],\"kind\":\"PASSTHROUGH\",\"mappingEdgeKey\":null,\"sourceFactIds\":[]},"
                + "\"derivationVersion\":\"WORKFLOW_DATAFLOW_V1\",\"limits\":{\"maxBytes\":32768,\"maxDepth\":8,\"maxEntries\":512,\"maxNumberChars\":128,\"maxStringBytes\":4096},"
                + "\"originFacts\":{\"producerBindings\":{},\"reducerBindings\":{},\"sourceFacts\":{}},\"projection\":[],"
                + "\"shape\":{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{},\"protection\":{\"classification\":\"NORMAL\",\"exposable\":true,\"writable\":true},\"sourceFactIds\":[]}}";
        int n = 1048576 - prefix.getBytes(StandardCharsets.UTF_8).length - suffix.getBytes(StandardCharsets.UTF_8).length;
        assertThat(Integer.toString(n)).hasSize(7);
        String key = "in:" + n + ":" + "x".repeat(n);
        String expected = prefix.replace("1048000", Integer.toString(n)) + "x".repeat(n) + suffix;
        VersionInput input = new VersionInput(AUTHOR, key, shape, WorkflowDataLimits.startInput(), empty, derivation, null);
        assertThat(expected.getBytes(StandardCharsets.UTF_8)).hasSize(1048576);
        assertThat(HASHER.dataContractVersion(input)).isEqualTo(sha(expected));
        assertThatThrownBy(() -> new VersionInput(AUTHOR, "in:" + (n + 1) + ":" + "x".repeat(n + 1), shape,
                WorkflowDataLimits.startInput(), empty, derivation, null)).isInstanceOf(WorkflowDataContractException.class)
                .extracting("code").isEqualTo(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }

    @Test
    void listBoundsNullableRequiredAndFactIdentityAreVersionInputsNotProjectionGuesses() {
        var attestation = attest(List.of());
        String fact = attestation.sourceFactId();
        var derivation = new WorkflowDataContractDerivation(Kind.PASSTHROUGH, List.of(), List.of(), null);
        List<String> versions = new ArrayList<>();
        for (int min : List.of(0, 1)) for (int max : List.of(3, 4)) for (boolean nullable : List.of(false, true)) for (boolean required : List.of(false, true)) {
            var list = new WorkflowValueShape.ListShape(nullable, NORMAL, List.of(), min, max,
                    new Scalar(WorkflowDataType.STRING, false, NORMAL, List.of()));
            var shape = new ObjectShape(false, NORMAL, List.of(fact), Map.of("values", new Property(required, list)));
            versions.add(HASHER.dataContractVersion(input(attestation, "in:5:start", shape, WorkflowDataLimits.startInput(), derivation, null)));
        }
        assertThat(versions).doesNotHaveDuplicates().hasSize(16);
        var envelope = new WorkflowDataContractSources.Envelope("start", WorkflowDataContractSources.EnvelopeVersion.FORM_RESULT_V1);
        String envelopeId = WorkflowDataContractSources.factId(envelope, HASHER);
        var envelopeInput = new VersionInput(AUTHOR, "in:5:start", new ObjectShape(false, NORMAL, List.of(envelopeId), Map.of()),
                WorkflowDataLimits.startInput(), new Catalog(Map.of(envelopeId, envelope), Map.of(), Map.of()), derivation, null);
        assertThat(HASHER.dataContractVersion(envelopeInput)).isNotEqualTo(HASHER.dataContractVersion(
                input(attestation, "in:5:start", attestation.shape(), WorkflowDataLimits.startInput(), derivation, null)));
    }

    private static WorkflowStartInputContractAttestor.Attestation attest(List<Map<String, Object>> fields) {
        var start = new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM,
                "start", 0, true, Map.of(), Map.of(), Map.of("startInput", Map.of("schemaVersion", 1,
                "mode", fields.isEmpty() ? "EMPTY" : "DECLARED", "fields", fields)), Map.of());
        var template = new WorkflowTemplate(null, 11L, null, "any-flow", "Flow", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, null, List.of(start), Map.of(), WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowDataContractSnapshotTest"), java.time.Instant.EPOCH));
        return new WorkflowStartInputContractAttestor(HASHER).attest(template);
    }

    private static String sha(String canonical) throws Exception {
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    }
}
