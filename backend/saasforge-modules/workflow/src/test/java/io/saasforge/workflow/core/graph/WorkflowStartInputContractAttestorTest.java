package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowStartInputContractAttestorTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
    private final WorkflowStartInputContractAttestor attestor = new WorkflowStartInputContractAttestor(hasher);

    @Test
    void emptyAttestationNeedsNoEndOrPersistedIdAndHasExactIndependentCallerFact() throws Exception {
        var result = attest(proposal("EMPTY", List.of()));
        assertThat(result.owner()).isEqualTo(new WorkflowDataContractOwner(11L, null, "arbitrary-flow", 3, null));
        assertThat(result.mode()).isEqualTo(WorkflowStartInputContractAttestor.Mode.EMPTY);
        assertThat(result.shape().nullable()).isFalse();
        assertThat(result.shape().properties()).isEmpty();
        assertThat(result.projection()).isEmpty();
        assertThat(result.limits()).isEqualTo(new WorkflowDataLimits(32768, 8, 512, 4096, 128));
        String proposalDigest = independentDigest("{\"fields\":[],\"mode\":\"EMPTY\",\"schemaVersion\":1}");
        assertThat(result.sourceFact().canonicalValue()).isEqualTo(Map.of(
                "kind", "CALLER_INPUT", "nodeKey", "arbitrary-start", "attestationVersion", "START_INPUT_V1",
                "proposalDigest", proposalDigest));
        assertThat(result.sourceFact().canonicalValue().keySet())
                .containsExactly("attestationVersion", "kind", "nodeKey", "proposalDigest");
        String fact = "{\"attestationVersion\":\"START_INPUT_V1\",\"kind\":\"CALLER_INPUT\","
                + "\"nodeKey\":\"arbitrary-start\",\"proposalDigest\":\"" + proposalDigest + "\"}";
        assertThat(result.sourceFactId()).isEqualTo(independentDigest(fact));
        assertSourceOnEveryNode(result.shape(), result.sourceFactId());
    }

    @Test
    void declaresEveryScalarAndScalarListWithoutCoercionOrBusinessClassification() {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (String type : List.of("BOOLEAN", "NUMBER", "STRING")) {
            fields.add(field(type.toLowerCase(Locale.ROOT), type, true, true));
            fields.add(listField(type.toLowerCase(Locale.ROOT) + "s", type, false, true));
        }
        var result = attest(proposal("DECLARED", fields));
        assertThat(result.mode()).isEqualTo(WorkflowStartInputContractAttestor.Mode.DECLARED);
        assertThat(result.projection()).containsExactly(
                projected("boolean", WorkflowDataType.BOOLEAN, null, true, true),
                projected("booleans", WorkflowDataType.LIST, WorkflowDataType.BOOLEAN, false, true),
                projected("number", WorkflowDataType.NUMBER, null, true, true),
                projected("numbers", WorkflowDataType.LIST, WorkflowDataType.NUMBER, false, true),
                projected("string", WorkflowDataType.STRING, null, true, true),
                projected("strings", WorkflowDataType.LIST, WorkflowDataType.STRING, false, true));
        for (String path : List.of("booleans", "numbers", "strings")) {
            var list = (ListShape) result.shape().properties().get(path).shape();
            assertThat(list.minItems()).isZero();
            assertThat(list.maxItems()).isEqualTo(128);
            assertThat(list.items()).isInstanceOf(Scalar.class);
            assertThat(list.items().nullable()).isFalse();
        }
        assertSourceOnEveryNode(result.shape(), result.sourceFactId());
    }

    @Test
    void implicitParentsAreNonnullableAndRequiredExactlyWhenADescendantIsRequired() {
        var result = attest(proposal("DECLARED", List.of(
                field("details.amount", "NUMBER", true, true),
                field("details.note", "STRING", false, false),
                field("optional.amount", "NUMBER", false, false))));
        assertThat(result.shape().properties().get("details").required()).isTrue();
        assertThat(result.shape().properties().get("optional").required()).isFalse();
        assertThat(result.shape().properties().get("details").shape().nullable()).isFalse();
        assertThat(result.shape().properties().get("optional").shape().nullable()).isFalse();
        assertThat(result.projection()).containsExactly(
                projected("details.amount", WorkflowDataType.NUMBER, null, true, true),
                projected("details.note", WorkflowDataType.STRING, null, false, false),
                projected("optional.amount", WorkflowDataType.NUMBER, null, false, false));
        assertSourceOnEveryNode(result.shape(), result.sourceFactId());
    }

    @Test
    void sameContentMayShareFactButNeverSubstitutesForExactAppTenantAndSnapshotOwner() {
        var proposal = proposal("DECLARED", List.of(field("amount", "NUMBER", true, false)));
        List<WorkflowDataContractOwner> owners = List.of(
                new WorkflowDataContractOwner(11L, null, "flow", 3, null),
                new WorkflowDataContractOwner(22L, null, "flow", 3, null),
                new WorkflowDataContractOwner(11L, 101L, "flow", 3, null),
                new WorkflowDataContractOwner(11L, 202L, "flow", 3, null),
                new WorkflowDataContractOwner(11L, 101L, "other", 4, 99L));
        String expectedFactId = attest(proposal).sourceFactId();
        for (WorkflowDataContractOwner owner : owners) {
            var result = attestor.attest(snapshot(owner, List.of(start("arbitrary-start", Map.of("startInput", proposal))),
                    WorkflowFlowMode.GRAPH));
            assertThat(result.owner()).isEqualTo(owner);
            assertThat(result.sourceFactId()).isEqualTo(expectedFactId);
        }
        assertThat(owners).doesNotHaveDuplicates();
    }

    @Test
    void graphKeyIsPreservedAndUnrelatedNodeConfigurationIsNotExamined() {
        String key = "开始:任意" + "x".repeat(260);
        var other = new WorkflowNodeTemplate("other", "Other", WorkflowNodeType.FORM, WorkflowOwnerType.PLATFORM,
                "form", 1, false, Map.of(), Map.of("ignored", new ExplosiveValue()), Map.of(), Map.of());
        var result = attestor.attest(snapshot(List.of(other,
                start(key, Map.of("startInput", proposal("EMPTY", List.of())))), WorkflowFlowMode.GRAPH));
        assertThat(result.sourceFact().nodeKey()).isEqualTo(key);
        assertThat(result.shape().properties()).isEmpty();
    }

    @Test
    void rejectsMissingAmbiguousOrInvalidStart() {
        var start = start("start", Map.of("startInput", proposal("EMPTY", List.of())));
        invalid(() -> attestor.attest(snapshot(List.of(), WorkflowFlowMode.GRAPH)));
        invalid(() -> attestor.attest(snapshot(List.of(start, start), WorkflowFlowMode.GRAPH)));
        for (String key : List.of("", " ", "\uD800", "\uDC00")) {
            invalid(() -> attestor.attest(snapshot(List.of(start(key, start.config())), WorkflowFlowMode.GRAPH)));
        }
        assertThatThrownBy(() -> attestor.attest(null)).isInstanceOf(IllegalArgumentException.class);
        var ownerInvalidSnapshot = new WorkflowTemplate(-1L, 11L, null, "flow", "Flow", WorkflowFlowMode.GRAPH,
                1, WorkflowTemplateStatus.DRAFT, null, List.of(start), Map.of(), WorkflowGraphDefinition.empty(),
                Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowStartInputContractAttestorTest"), java.time.Instant.EPOCH));
        assertThatThrownBy(() -> attestor.attest(ownerInvalidSnapshot)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nodeScanAccepts256AndRejects257BeforeInspectingProposal() {
        var nodes = new ArrayList<WorkflowNodeTemplate>();
        nodes.add(start("start", Map.of("startInput", proposal("EMPTY", List.of()))));
        IntStream.range(0, 255).forEach(index -> nodes.add(new WorkflowNodeTemplate("form" + index, "Form",
                WorkflowNodeType.FORM, WorkflowOwnerType.PLATFORM, "form", index, false, Map.of(), Map.of(), Map.of(), Map.of())));
        assertThat(attestor.attest(snapshot(nodes, WorkflowFlowMode.GRAPH)).mode())
                .isEqualTo(WorkflowStartInputContractAttestor.Mode.EMPTY);
        nodes.add(nodes.getLast());
        limit(() -> attestor.attest(snapshot(nodes, WorkflowFlowMode.GRAPH)));
    }

    @Test
    void absentProposalAloneIsRequiredAndEveryMalformedPresentProposalIsInvalid() {
        failure(() -> attestor.attest(snapshot(List.of(start("start", Map.of())), WorkflowFlowMode.GRAPH)),
                "WORKFLOW_START_INPUT_CONTRACT_REQUIRED");
        for (Object malformed : Arrays.asList(null, List.of(), "EMPTY", true, 1, Map.of())) {
            invalid(() -> attest(malformed));
        }
        var valid = proposal("EMPTY", List.of());
        for (String key : valid.keySet()) {
            var missing = new LinkedHashMap<>(valid);
            missing.remove(key);
            invalid(() -> attest(missing));
        }
        for (Object mode : Arrays.asList(null, "empty", "DECLARED ", "UNKNOWN", 1, true)) {
            invalid(() -> attest(replace(valid, "mode", mode)));
        }
        for (Object fields : Arrays.asList(null, "fields", Map.of(), 1, true)) {
            invalid(() -> attest(replace(valid, "fields", fields)));
        }
    }

    @Test
    void schemaVersionReusesExactIntegerLanguageAndNeverAcceptsDecimalOrStringOne() {
        for (Object version : List.of((byte) 1, (short) 1, 1, 1L, BigInteger.ONE)) {
            assertThat(attest(replace(proposal("EMPTY", List.of()), "schemaVersion", version)).projection()).isEmpty();
        }
        for (Object version : Arrays.asList(null, 0, 2, -1, 1.0F, 1.0D, BigDecimal.ONE, "1", true,
                Long.MAX_VALUE, BigInteger.ONE.shiftLeft(100))) {
            invalid(() -> attest(replace(proposal("EMPTY", List.of()), "schemaVersion", version)));
        }
    }

    @Test
    void everyFieldKeyTypeBooleanAndListElementDeclarationIsExact() {
        var field = field("amount", "NUMBER", true, false);
        for (String key : field.keySet()) {
            var missing = new LinkedHashMap<>(field);
            missing.remove(key);
            invalid(() -> attest(proposal("DECLARED", List.of(missing))));
        }
        for (Object value : Arrays.asList(null, "true", "false", 0, 1)) {
            for (String booleanKey : List.of("required", "nullable")) {
                invalid(() -> attest(proposal("DECLARED", List.of(replace(field, booleanKey, value)))));
            }
        }
        for (Object value : Arrays.asList(null, "OBJECT", "number", "NUMBER ", 1, true)) {
            invalid(() -> attest(proposal("DECLARED", List.of(replace(field, "type", value)))));
        }
        for (Object value : Arrays.asList(null, 1, true, Map.of("nested", new ExplosiveValue()))) {
            invalid(() -> attest(proposal("DECLARED", List.of(replace(field, "path", value)))));
        }
        invalid(() -> attest(proposal("DECLARED", List.of(replace(field, "elementType", "STRING")))));
        invalid(() -> attest(proposal("DECLARED", List.of(replace(field, "type", "LIST")))));
        for (Object element : Arrays.asList(null, "LIST", "OBJECT", "string", 1, true)) {
            invalid(() -> attest(proposal("DECLARED", List.of(replace(listField("items", "STRING", false, false),
                    "elementType", element)))));
        }
        for (Object malformed : Arrays.asList(null, "field", 1, List.of())) {
            invalid(() -> attest(proposal("DECLARED", Arrays.asList(malformed))));
        }
    }

    @Test
    void rejectsUnknownAuthorityAndArbitraryAttributesBeforeTraversingTheirValues() {
        List<String> unknown = List.of("unknown", "appId", "tenantId", "actorId", "scope", "authority", "classification",
                "exposable", "writable", "source", "sourceFactIds", "provenance", "contractKey", "contractVersion",
                "digest", "proposalDigest", "limits", "schema", "\uD800", "sensitive-key".repeat(500));
        for (String key : unknown) {
            invalid(() -> attest(replace(proposal("EMPTY", List.of()), key, new ExplosiveValue())));
            invalid(() -> attest(proposal("DECLARED", List.of(replace(field("amount", "NUMBER", true, false),
                    key, Map.of("finite", List.of(Map.of("opaque", new ExplosiveValue()))))))));
        }
        invalid(() -> attest(proposal("DECLARED", List.of(replace(field("amount", "NUMBER", true, false),
                "required", Map.of("finite", List.of(1, 2, 3)))))));
    }

    @Test
    void fieldCountModeAndEveryPathLengthBoundaryAreInclusive() {
        invalid(() -> attest(proposal("DECLARED", List.of())));
        invalid(() -> attest(proposal("EMPTY", List.of(field("x", "STRING", false, false)))));
        assertThat(attest(proposal("DECLARED", List.of(field("x", "STRING", false, false)))).projection()).hasSize(1);
        var fields = IntStream.range(0, 64).mapToObj(index -> field("field" + index, "STRING", false, false)).toList();
        assertThat(attest(proposal("DECLARED", fields)).projection()).hasSize(64);
        var excessive = new ArrayList<>(fields);
        excessive.add(field("extra", "STRING", false, false));
        limit(() -> attest(proposal("DECLARED", excessive)));
        for (String path : List.of("a.b.c.d.e.f.g.h", "x".repeat(64),
                "a".repeat(64) + "." + "b".repeat(64) + "." + "c".repeat(64) + "." + "d".repeat(61))) {
            assertThat(attest(proposal("DECLARED", List.of(field(path, "NUMBER", true, false)))).projection())
                    .extracting(WorkflowDataField::path).containsExactly(path);
        }
        for (String path : List.of("a.b.c.d.e.f.g.h.i", "x".repeat(65),
                "a".repeat(64) + "." + "b".repeat(64) + "." + "c".repeat(64) + "." + "d".repeat(62))) {
            limit(() -> attest(proposal("DECLARED", List.of(field(path, "NUMBER", true, false)))));
        }
        var deepestList = attest(proposal("DECLARED", List.of(listField("a.b.c.d.e.f.g.h", "STRING", true, false))));
        assertThat(deepestList.limits().maxDepth()).isEqualTo(8);
        assertThat(deepestList.projection()).containsExactly(projected("a.b.c.d.e.f.g.h", WorkflowDataType.LIST,
                WorkflowDataType.STRING, true, false));
    }

    @Test
    void validFieldGrammarCannotWaiveWholeShapeNodeBudget() {
        var fields = IntStream.range(0, 64).mapToObj(index -> field("f" + index + ".a.b.c", "NUMBER", false, false)).toList();
        limit(() -> attest(proposal("DECLARED", fields)));
    }

    @Test
    void independentCanonicalProposalBytesAcceptExactly16384AndReject16385() {
        var exact = byteFixture(16384);
        var excess = byteFixture(16385);
        assertThat(exact.canonical().getBytes(StandardCharsets.UTF_8)).hasSize(16384);
        assertThat(excess.canonical().getBytes(StandardCharsets.UTF_8)).hasSize(16385);
        assertThat(hasher.canonicalJsonBytes(exact.proposal())).isEqualTo(exact.canonical().getBytes(StandardCharsets.UTF_8));
        assertThat(hasher.canonicalJsonBytes(excess.proposal())).isEqualTo(excess.canonical().getBytes(StandardCharsets.UTF_8));
        var accepted = attest(exact.proposal());
        assertThat(accepted.projection()).hasSize(64);
        assertThat(shapeCount(accepted.shape())).isEqualTo(68);
        limit(() -> attest(excess.proposal()));
    }

    @Test
    void rejectsDuplicateOverlappingAndMalformedPathsWithoutInventingEscaping() {
        for (String path : List.of("", " ", "a..b", ".a", "a.", "a-b", "a[0]", "$", "$.a", "a.*", "中", "\uD800")) {
            invalid(() -> attest(proposal("DECLARED", List.of(field(path, "NUMBER", true, false)))));
        }
        for (List<String> paths : List.of(List.of("a", "a"), List.of("a", "a.b"), List.of("a.b", "a"))) {
            invalid(() -> attest(proposal("DECLARED", paths.stream().map(path -> field(path, "NUMBER", true, false)).toList())));
        }
    }

    @Test
    void rejectsAllReservedSegmentsUnderAsciiCaseAndUnderscoreNormalizationAtEveryDepth() {
        for (String reserved : List.of("appId", "tenantId", "sourceAppId", "principalId", "actorId", "sessionId",
                "permission", "permissions", "role", "roles", "createdBy", "updatedBy", "reviewedBy",
                "securityContext", "password", "accessToken", "refreshToken", "secret", "credential")) {
            for (String variant : List.of(reserved, reserved.toUpperCase(Locale.ROOT),
                    "_" + String.join("_", reserved.split("")) + "_")) {
                for (String path : List.of(variant, "details." + variant)) {
                    invalid(() -> attest(proposal("DECLARED", List.of(field(path, "STRING", false, false)))));
                }
            }
        }
        for (String root : List.of("workflow", "variables", "evaluation")) {
            for (String variant : List.of(root, root.toUpperCase(Locale.ROOT), "_" + root + "_")) {
                invalid(() -> attest(proposal("DECLARED", List.of(field(variant + ".amount", "NUMBER", true, false)))));
            }
            var nested = attest(proposal("DECLARED", List.of(field("details." + root, "STRING", false, false))));
            assertThat(nested.projection().getFirst().path()).isEqualTo("details." + root);
        }
        for (String forbidden : List.of("__proto__", "prototype", "constructor", "app-id", "source-app-id")) {
            for (String path : List.of(forbidden, "details." + forbidden)) {
                invalid(() -> attest(proposal("DECLARED", List.of(field(path, "STRING", false, false)))));
            }
        }
        var ordinary = attest(proposal("DECLARED", List.of(field("ordinaryArbitraryName", "STRING", false, false))));
        assertThat(ordinary.projection().getFirst().classification()).isEqualTo(WorkflowDataClassification.NORMAL);
    }

    @Test
    void canonicalProposalIgnoresDeclarationOrderWhileOldAuthoringOrderStillMatters() {
        var firstFields = List.of(field("z", "NUMBER", true, false), field("a", "STRING", false, true));
        var secondFields = List.of(new LinkedHashMap<>(firstFields.get(1)), new LinkedHashMap<>(firstFields.get(0)));
        var first = candidate(proposal("DECLARED", firstFields));
        var second = candidate(proposal("DECLARED", secondFields));
        var firstResult = attestor.attest(first);
        var secondResult = attestor.attest(second);
        assertThat(firstResult.sourceFact()).isEqualTo(secondResult.sourceFact());
        assertThat(firstResult.sourceFactId()).isEqualTo(secondResult.sourceFactId());
        assertThat(firstResult.shape()).isEqualTo(secondResult.shape());
        assertThat(hasher.authoringDigest(first)).isNotEqualTo(hasher.authoringDigest(second));
        for (Map<String, Object> changed : List.of(replace(firstFields.getFirst(), "type", "STRING"),
                replace(firstFields.getFirst(), "nullable", true), replace(firstFields.getFirst(), "path", "renamed"),
                replace(firstFields.getFirst(), "required", false))) {
            var changedResult = attest(proposal("DECLARED", List.of(changed, firstFields.get(1))));
            assertThat(changedResult.sourceFactId()).isNotEqualTo(firstResult.sourceFactId());
            assertThat(hasher.valueShapeDigest(changedResult.shape())).isNotEqualTo(hasher.valueShapeDigest(firstResult.shape()));
        }
    }

    @Test
    void mutableAuthorInputAndReturnedCollectionsCannotChangeAttestedMetadata() {
        var field = new LinkedHashMap<>(field("amount", "NUMBER", true, false));
        var fields = new ArrayList<>(List.of(field));
        var proposal = new LinkedHashMap<>(proposal("DECLARED", fields));
        var snapshot = candidate(proposal);
        var result = attestor.attest(snapshot);
        field.put("type", "STRING");
        fields.clear();
        proposal.put("mode", "EMPTY");
        assertThat(attestor.attest(snapshot).shape()).isEqualTo(result.shape());
        assertThat(result.projection()).containsExactly(projected("amount", WorkflowDataType.NUMBER, null, true, false));
        assertThatThrownBy(() -> result.projection().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.sourceFact().canonicalValue().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.shape().properties().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void sourceFactConstructorKeepsOnlyFixedDiscriminatorsAndValidatesTypedMetadata() {
        for (String key : new String[]{null, "", " ", "\uD800"}) {
            assertThatThrownBy(() -> new WorkflowStartInputContractAttestor.CallerInputSourceFact(key, "sha256:" + "1".repeat(64)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String digest : new String[]{null, "", "raw-sensitive-value", "sha256:" + "A".repeat(64)}) {
            assertThatThrownBy(() -> new WorkflowStartInputContractAttestor.CallerInputSourceFact("start", digest))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("raw-sensitive-value");
        }
        assertThatThrownBy(() -> new WorkflowStartInputContractAttestor(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void manualInputRequiresClosedTypedShapeAndDistinguishesNullFromAbsent() {
        var input = new WorkflowStartInputValidator(hasher);
        var contract = attest(proposal("DECLARED", List.of(field("order.total", "NUMBER", true, false),
                field("accepted", "BOOLEAN", true, true), listField("tags", "STRING", false, false))));
        var valid = new LinkedHashMap<String, Object>();
        valid.put("order", Map.of("total", new BigDecimal("9.42")));
        valid.put("accepted", null);
        input.validate(contract, valid);
        valid.put("tags", List.of("one", "two"));
        input.validate(contract, valid);
        for (var bad : List.of(Map.of("unexpected", true), Map.of("order", Map.of("total", "9.42")),
                Map.of("order", Map.of("total", 12, "extra", 0)), Map.of("tags", List.of("one", 2)),
                Map.of("tags", List.of("字".repeat(1500))), Map.of("tags", java.util.Collections.nCopies(129, "x")),
                Map.of("tags", java.util.Collections.nCopies(100, "x".repeat(350))), Map.of("accepted", 1))) {
            var candidate = new LinkedHashMap<>(valid);
            candidate.putAll(bad);
            assertThatThrownBy(() -> input.validate(contract, candidate))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
        }
        valid.remove("accepted");
        assertThatThrownBy(() -> input.validate(contract, valid))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        var empty = attest(proposal("EMPTY", List.of()));
        input.validate(empty, Map.of());
        assertThatThrownBy(() -> input.validate(empty, Map.of("extra", true)))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }

    private WorkflowStartInputContractAttestor.Attestation attest(Object proposal) {
        return attestor.attest(candidate(proposal));
    }

    private WorkflowTemplate candidate(Object proposal) {
        var config = new LinkedHashMap<String, Object>();
        config.put("startInput", proposal);
        return snapshot(List.of(start("arbitrary-start", config)), WorkflowFlowMode.GRAPH);
    }

    private WorkflowTemplate snapshot(List<WorkflowNodeTemplate> nodes, WorkflowFlowMode mode) {
        return snapshot(new WorkflowDataContractOwner(11L, null, "arbitrary-flow", 3, null), nodes, mode);
    }

    private WorkflowTemplate snapshot(WorkflowDataContractOwner owner, List<WorkflowNodeTemplate> nodes, WorkflowFlowMode mode) {
        return new WorkflowTemplate(owner.templateId(), owner.appId(), owner.tenantId(), owner.flowCode(), "Flow", mode,
                owner.templateVersion(), WorkflowTemplateStatus.DRAFT, null, nodes, Map.of(), WorkflowGraphDefinition.empty(),
                Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(
                        MetadataMaintenanceActor.system("test:workflow-input-contract"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate start(String key, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM,
                "start", 0, true, Map.of(), Map.of(), config, Map.of());
    }

    private static Map<String, Object> proposal(String mode, List<?> fields) {
        return Map.of("schemaVersion", 1, "mode", mode, "fields", fields);
    }

    private static Map<String, Object> field(String path, String type, boolean required, boolean nullable) {
        return Map.of("path", path, "type", type, "required", required, "nullable", nullable);
    }

    private static Map<String, Object> listField(String path, String elementType, boolean required, boolean nullable) {
        return replace(field(path, "LIST", required, nullable), "elementType", elementType);
    }

    private static Map<String, Object> replace(Map<String, Object> original, String key, Object value) {
        var result = new LinkedHashMap<>(original);
        result.put(key, value);
        return result;
    }

    private static WorkflowDataField projected(String path, WorkflowDataType type, WorkflowDataType elementType,
            boolean required, boolean nullable) {
        return new WorkflowDataField(path, type, elementType, required, nullable, WorkflowDataClassification.NORMAL, true, true);
    }

    private void assertSourceOnEveryNode(WorkflowValueShape shape, String factId) {
        assertThat(shape.sourceFactIds()).containsExactly(factId);
        assertThat(shape.protection()).isEqualTo(new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true));
        if (shape instanceof ObjectShape object) {
            object.properties().values().forEach(property -> assertSourceOnEveryNode(property.shape(), factId));
        } else if (shape instanceof ListShape list) {
            assertSourceOnEveryNode(list.items(), factId);
        }
    }

    private static int shapeCount(WorkflowValueShape shape) {
        return switch (shape) {
            case ObjectShape object -> 1 + object.properties().values().stream().mapToInt(property -> shapeCount(property.shape())).sum();
            case ListShape list -> 1 + shapeCount(list.items());
            case Scalar ignored -> 1;
        };
    }

    private static String independentDigest(String canonical) throws Exception {
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private static ByteFixture byteFixture(int targetBytes) {
        String common = "a".repeat(64) + "." + "b".repeat(64) + "." + "c".repeat(32) + ".";
        List<String> paths = IntStream.range(0, 64).mapToObj(index -> common + String.format("f%02d", index)).toList();
        int extra = targetBytes - canonicalFields(paths).getBytes(StandardCharsets.UTF_8).length;
        assertThat(extra).isBetween(0, 64 * 60);
        List<String> padded = IntStream.range(0, 64)
                .mapToObj(index -> paths.get(index) + "x".repeat(extra / 64 + (index < extra % 64 ? 1 : 0))).toList();
        assertThat(padded).allSatisfy(path -> assertThat(path.length()).isLessThanOrEqualTo(256));
        return new ByteFixture(proposal("DECLARED", padded.stream().map(path -> field(path, "STRING", false, false)).toList()),
                canonicalFields(padded));
    }

    private static String canonicalFields(List<String> paths) {
        return "{\"fields\":[" + String.join(",", paths.stream().sorted()
                .map(path -> "{\"nullable\":false,\"path\":\"" + path + "\",\"required\":false,\"type\":\"STRING\"}").toList())
                + "],\"mode\":\"DECLARED\",\"schemaVersion\":1}";
    }

    private static void invalid(Runnable action) {
        failure(action, "WORKFLOW_START_INPUT_CONTRACT_INVALID");
    }

    private static void limit(Runnable action) {
        failure(action, "WORKFLOW_DATA_CONTRACT_LIMIT");
    }

    private static void failure(Runnable action, String expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(WorkflowDataContractException.class, exception -> {
            assertThat(exception.code()).isEqualTo(expected);
            assertThat(exception.getCause()).isNull();
            assertThat(exception.getStackTrace()).isEmpty();
            assertThat(exception.getMessage()).isIn("Workflow START input contract is required",
                    "Workflow START input contract is invalid", "Workflow data contract limit exceeded");
        });
    }

    private record ByteFixture(Map<String, Object> proposal, String canonical) {
    }

    private static final class ExplosiveValue {
        @Override
        public String toString() {
            throw new AssertionError("Unknown values must not be inspected or logged");
        }

        public String getValue() {
            throw new AssertionError("Unknown values must not be serialized");
        }
    }
}
