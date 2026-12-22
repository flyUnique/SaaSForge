package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowValueShape;
import io.saasforge.workflow.core.graph.WorkflowDataContractSnapshot;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources;
import io.saasforge.workflow.core.graph.WorkflowDataContractDerivation;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateContentHasherTest {

    private static final String AUTHORING_DIGEST = "sha256:" + "a".repeat(64);

    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher(new tools.jackson.databind.json.JsonMapper());

    @Test
    void oldAuthoringProjectionHasIndependentNullNumericUnicodeAndOrderedFixture() throws Exception {
        assertThat(hasher.authoringDigest(authoringFixture())).isEqualTo(independentDigest(authoringFixtureJson()));
    }

    @Test
    void authoringValueIsTheExactReadOnlyShallowProjection() throws Exception {
        WorkflowTemplate template = authoringFixture();
        Map<String, Object> value = hasher.authoringValue(template);
        assertThat(hasher.canonicalJsonBytes(value)).isEqualTo(authoringFixtureJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(value).containsOnlyKeys("flowMode", "serviceScope", "nodes", "templateConfig", "graph");
        assertThat(value.get("serviceScope")).isNull();
        assertThat(value.get("templateConfig")).isSameAs(template.templateConfig());
        Map<String, Object> graph = objectMap(value.get("graph"));
        assertThat(graph).containsOnlyKeys("edges", "limits");
        assertThat(graph.get("limits")).isSameAs(template.graphDefinition().limits());
        List<Object> nodes = objectList(value.get("nodes"));
        Map<String, Object> node = objectMap(nodes.getFirst());
        assertThat(node).containsOnlyKeys("nodeKey", "nodeName", "nodeType", "ownerType", "viewCode", "sortNo",
                "required", "nextRules", "actionSchema", "config", "extension");
        assertThat(node.get("nextRules")).isSameAs(template.nodes().getFirst().nextRules());
        assertThat(node.get("actionSchema")).isSameAs(template.nodes().getFirst().actionSchema());
        assertThat(node.get("config")).isSameAs(template.nodes().getFirst().config());
        assertThat(node.get("extension")).isSameAs(template.nodes().getFirst().extension());
        List<Object> edges = objectList(graph.get("edges"));
        assertThat(edges).extracting(edge -> objectMap(edge).get("edgeKey")).containsExactly("z", "a");
        Map<String, Object> edge = objectMap(edges.getFirst());
        assertThat(edge).containsOnlyKeys("edgeKey", "sourceNodeKey", "sourcePort", "targetNodeKey", "inputMapping");
        assertThat(edge.get("inputMapping")).isSameAs(template.graphDefinition().edges().getFirst().inputMapping());
        for (Map<String, Object> wrapper : List.of(value, graph, node, edge)) {
            assertThatThrownBy(() -> wrapper.put("mutation", true)).isInstanceOf(UnsupportedOperationException.class);
        }
        for (List<Object> list : List.of(nodes, edges)) {
            assertThatThrownBy(() -> list.add(Map.of())).isInstanceOf(UnsupportedOperationException.class);
        }
        assertThat(hasher.authoringDigest(template)).isEqualTo(independentDigest(authoringFixtureJson()));
    }

    private WorkflowTemplate authoringFixture() {
        var node = new WorkflowNodeTemplate("中:x", "N", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM,
                "v", 2, false, Map.of("ports", List.of("z", "a")), Map.of("a", true),
                Map.of("n", new BigDecimal("1000.00")), Map.of("e", "\n"));
        return new WorkflowTemplate(null, 23L, 45L, "ignored", "Ignored", WorkflowFlowMode.GRAPH, 7,
                WorkflowTemplateStatus.DRAFT, null, List.of(node), Map.of("x", java.util.Arrays.asList(null, "😀")),
                new WorkflowGraphDefinition(List.of(
                        new WorkflowGraphEdge("z", "中:x", "z", "end", Map.of("x", "$.a")),
                        new WorkflowGraphEdge("a", "中:x", "a", "end", Map.of())),
                        Map.of("n", 4L), Map.of("excluded", "designer")),
                Map.of("excluded", "compiled"), "excluded", "excluded", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateContentHasherTest"), java.time.Instant.EPOCH));
    }

    private String authoringFixtureJson() {
        return "{\"flowMode\":\"GRAPH\",\"graph\":{\"edges\":["
                + "{\"edgeKey\":\"z\",\"inputMapping\":{\"x\":\"$.a\"},\"sourceNodeKey\":\"中:x\",\"sourcePort\":\"z\",\"targetNodeKey\":\"end\"},"
                + "{\"edgeKey\":\"a\",\"inputMapping\":{},\"sourceNodeKey\":\"中:x\",\"sourcePort\":\"a\",\"targetNodeKey\":\"end\"}],\"limits\":{\"n\":4}},"
                + "\"nodes\":[{\"actionSchema\":{\"a\":true},\"config\":{\"n\":1E+3},\"extension\":{\"e\":\"\\n\"},"
                + "\"nextRules\":{\"ports\":[\"z\",\"a\"]},\"nodeKey\":\"中:x\",\"nodeName\":\"N\",\"nodeType\":\"START\","
                + "\"ownerType\":\"PLATFORM\",\"required\":false,\"sortNo\":2,\"viewCode\":\"v\"}],"
                + "\"serviceScope\":null,\"templateConfig\":{\"x\":[null,\"😀\"]}}";
    }

    @Test
    void dataContractVersionHasAnIndependentEightKeyOracleIncludingExplicitNulls() throws Exception {
        var root = new WorkflowValueShape.ObjectShape(false, new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true), List.of(), Map.of());
        var input = new WorkflowDataContractSnapshot.VersionInput(AUTHORING_DIGEST, "in:1:x", root, WorkflowDataLimits.startInput(),
                new WorkflowDataContractSources.Catalog(Map.of(), Map.of(), Map.of()), new WorkflowDataContractDerivation(
                WorkflowDataContractDerivation.Kind.PASSTHROUGH, List.of(), List.of(), null), null);
        String canonical = "{\"authoringDigest\":\"" + AUTHORING_DIGEST + "\",\"contractKey\":\"in:1:x\","
                + "\"derivation\":{\"directMappingSemantics\":null,\"inputContractIds\":[],\"kind\":\"PASSTHROUGH\",\"mappingEdgeKey\":null,\"sourceFactIds\":[]},"
                + "\"derivationVersion\":\"WORKFLOW_DATAFLOW_V1\",\"limits\":{\"maxBytes\":32768,\"maxDepth\":8,\"maxEntries\":512,\"maxNumberChars\":128,\"maxStringBytes\":4096},"
                + "\"originFacts\":{\"producerBindings\":{},\"reducerBindings\":{},\"sourceFacts\":{}},\"projection\":[],"
                + "\"shape\":{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{},\"protection\":{\"classification\":\"NORMAL\",\"exposable\":true,\"writable\":true},\"sourceFactIds\":[]}}";
        assertThat(hasher.canonicalJsonBytes(input.canonicalValue())).isEqualTo(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(hasher.dataContractVersion(input)).isEqualTo(independentDigest(canonical));
    }

    @Test
    void legacyContractIdentityUsesExactUnicodeAndDoesNotNormalizeOrTrim() throws Exception {
        assertThat(hasher.inputContractDigest(" 客户:e\u0301 ", "v1"))
                .isEqualTo(independentDigest("{\"contractKey\":\" 客户:e\u0301 \",\"contractVersion\":\"v1\"}"));
        assertThat(hasher.inputContractDigest(" 客户:e\u0301 ", "v1"))
                .isNotEqualTo(hasher.inputContractDigest("客户:é", "v1"));
    }

    @Test
    void v1ReleaseAndEscapedNumericContentKeepIndependentCanonicalDigests() throws Exception {
        Map<String, Object> content = Map.of("z", java.util.Arrays.asList(true, null, "\n\"\\中"),
                "a", new BigDecimal("1000.00"));
        String canonical = "{\"a\":1E+3,\"z\":[true,null,\"\\n\\\"\\\\中\"]}";
        assertThat(hasher.graphDigest(content)).isEqualTo(independentDigest(canonical));
        Map<String, Object> release = new LinkedHashMap<>(Map.of(
                "graph", content, "conditions", Map.of(), "edgeInputMappings", Map.of(),
                "release", Map.of("authoringDigest", AUTHORING_DIGEST)));
        release.put("ignoredExtension", "kept outside v1 hash");
        String canonicalRelease = "{\"authoringDigest\":\"" + AUTHORING_DIGEST
                + "\",\"conditions\":{},\"edgeInputMappings\":{},\"graph\":" + canonical + "}";
        assertThat(hasher.releaseHash(AUTHORING_DIGEST, release))
                .isEqualTo(independentDigest(canonicalRelease));
    }

    private String independentDigest(String canonical) throws Exception {
        return "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void additiveCanonicalBytesUseFixedEmitterAndReturnFreshArrays() throws Exception {
        Map<String, Object> input = Map.of("b", java.util.Arrays.asList(true, null), "a", new BigDecimal("1.00"));
        String expected = "{\"a\":1,\"b\":[true,null]}";
        assertThat(hasher.canonicalJsonBytes(input)).isEqualTo(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(hasher.canonicalJsonDigest(input)).isEqualTo(independentDigest(expected));
        byte[] first = hasher.canonicalJsonBytes(input);
        first[0] = 'x';
        assertThat(hasher.canonicalJsonBytes(input)[0]).isEqualTo((byte) '{');
        assertThat(hasher.canonicalJsonBytes(null)).isEqualTo("null".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void shapeDigestIncludesAllSemanticMetadataAndSourcesButNotCollectionOrdering() throws Exception {
        var normal = new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true);
        var scalar = new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false, normal, List.of());
        String canonical = "{\"kind\":\"SCALAR\",\"nullable\":false,\"protection\":{\"classification\":\"NORMAL\","
                + "\"exposable\":true,\"writable\":true},\"sourceFactIds\":[],\"type\":\"NUMBER\"}";
        String baseline = hasher.valueShapeDigest(scalar);
        assertThat(baseline).isEqualTo(independentDigest(canonical));
        for (WorkflowValueShape changed : List.of(
                new WorkflowValueShape.Scalar(WorkflowDataType.STRING, false, normal, List.of()),
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, true, normal, List.of()),
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false, normal, List.of(digest('1'))),
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false,
                        new WorkflowValueShape.Protection(WorkflowDataClassification.PERSONAL, true, true), List.of()),
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false,
                        new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, false, true), List.of()),
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false,
                        new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, false), List.of()),
                new WorkflowValueShape.ObjectShape(false, normal, List.of(), Map.of()),
                new WorkflowValueShape.ListShape(false, normal, List.of(), 0, 2, scalar))) {
            assertThat(hasher.valueShapeDigest(changed)).isNotEqualTo(baseline);
        }
        var list = new WorkflowValueShape.ListShape(false, normal, List.of(), 0, 2, scalar);
        assertThat(hasher.valueShapeDigest(new WorkflowValueShape.ListShape(false, normal, List.of(), 1, 2, scalar)))
                .isNotEqualTo(hasher.valueShapeDigest(list));
        assertThat(hasher.valueShapeDigest(new WorkflowValueShape.ListShape(false, normal, List.of(), 0, 3, scalar)))
                .isNotEqualTo(hasher.valueShapeDigest(list));
        var root = new WorkflowValueShape.ObjectShape(false, normal, List.of(digest('2'), digest('1')),
                Map.of("a", new WorkflowValueShape.Property(true, scalar), "b", new WorkflowValueShape.Property(false, list)));
        Map<String, WorkflowValueShape.Property> reordered = new LinkedHashMap<>();
        reordered.put("b", root.properties().get("b"));
        reordered.put("a", root.properties().get("a"));
        assertThat(hasher.valueShapeDigest(new WorkflowValueShape.ObjectShape(false, normal,
                List.of(digest('1'), digest('2'), digest('1')), reordered))).isEqualTo(hasher.valueShapeDigest(root));
        reordered.put("a", new WorkflowValueShape.Property(false, scalar));
        assertThat(hasher.valueShapeDigest(new WorkflowValueShape.ObjectShape(false, normal, root.sourceFactIds(), reordered)))
                .isNotEqualTo(hasher.valueShapeDigest(root));
        reordered.remove("a");
        reordered.put("renamed", root.properties().get("a"));
        assertThat(hasher.valueShapeDigest(new WorkflowValueShape.ObjectShape(false, normal, root.sourceFactIds(), reordered)))
                .isNotEqualTo(hasher.valueShapeDigest(root));
    }

    @Test
    void canonicalGraphAndContractDigestsUseTheFixedWorkflowJsonEmitter() throws Exception {
        String canonicalContract = "{\"contractKey\":\"contract\",\"contractVersion\":\"v1\"}";
        String expected = "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonicalContract.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(hasher.inputContractDigest("contract", "v1")).isEqualTo(expected);
        Map<String, Object> graph = Map.of("edges", List.of(), "endNodeKeys", List.of("end"), "startNodeKey", "start");
        String canonicalGraph = "{\"edges\":[],\"endNodeKeys\":[\"end\"],\"startNodeKey\":\"start\"}";
        String graphExpected = "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonicalGraph.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(hasher.graphDigest(graph)).isEqualTo(graphExpected);
        assertThatThrownBy(() -> hasher.graphDigest(Map.of("graphDigest", expected))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new WorkflowTemplateContentHasher(JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build())
                .graphDigest(graph)).isEqualTo(graphExpected);
    }

    @Test
    void authoringDigestCoversEveryExecutionAuthoringSurface() {
        WorkflowTemplate baseline = template(
                9001L,
                11L,
                null,
                "risk_flow",
                "Risk flow",
                WorkflowFlowMode.GRAPH,
                3,
                WorkflowTemplateStatus.DRAFT,
                "company-onboarding",
                List.of(conditionNode(providerPlan(), Map.of("submit", true), Map.of("audit", "v1"))),
                Map.of("strict", true),
                Map.of("input.risk", "context.risk"),
                Map.of("maxNodeExecutions", 50),
                Map.of("viewport", Map.of("zoom", 1)),
                Map.of(),
                null,
                "baseline",
                null
        );
        String digest = hasher.authoringDigest(baseline);

        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), "tax-review",
                baseline.nodes(), baseline.templateConfig(), baseline.graphDefinition()))).isNotEqualTo(digest);
        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), baseline.serviceScope(),
                List.of(conditionNode(providerPlan(), Map.of("submit", false), Map.of("audit", "v1"))),
                baseline.templateConfig(), baseline.graphDefinition()))).isNotEqualTo(digest);
        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), baseline.serviceScope(),
                List.of(conditionNode(providerPlan(), Map.of("submit", true), Map.of("audit", "v2"))),
                baseline.templateConfig(), baseline.graphDefinition()))).isNotEqualTo(digest);
        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), baseline.serviceScope(),
                baseline.nodes(), Map.of("strict", false), baseline.graphDefinition()))).isNotEqualTo(digest);
        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), baseline.serviceScope(),
                baseline.nodes(), baseline.templateConfig(), graph(
                        Map.of("input.risk", "context.score"), baseline.graphDefinition().limits(),
                        baseline.graphDefinition().designerPayload())))).isNotEqualTo(digest);
        assertThat(hasher.authoringDigest(copy(baseline, baseline.flowMode(), baseline.serviceScope(),
                baseline.nodes(), baseline.templateConfig(), graph(
                        baseline.graphDefinition().edges().getFirst().inputMapping(),
                        Map.of("maxNodeExecutions", 51), baseline.graphDefinition().designerPayload()))))
                .isNotEqualTo(digest);

        for (String field : List.of(
                "normalizedExpressionDigest",
                "functionRegistryDigest",
                "contextSchemaDigest",
                "policyDigest",
                "sourceDigest"
        )) {
            Map<String, Object> changedPlan = new LinkedHashMap<>(providerPlan());
            changedPlan.put(field, digest('f'));
            WorkflowTemplate changed = copy(
                    baseline,
                    baseline.flowMode(),
                    baseline.serviceScope(),
                    List.of(conditionNode(changedPlan, Map.of("submit", true), Map.of("audit", "v1"))),
                    baseline.templateConfig(),
                    baseline.graphDefinition()
            );
            assertThat(hasher.authoringDigest(changed)).as(field).isNotEqualTo(digest);
        }
    }

    @Test
    void authoringDigestExcludesIdentityLifecycleCompiledAndDesignerData() {
        WorkflowTemplate first = template(
                1L, 11L, null, "flow-a", "Flow A", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, "scope", List.of(conditionNode(providerPlan(), Map.of(), Map.of())),
                Map.of("strict", true), Map.of("value", "input.value"), Map.of("max", 10),
                Map.of(
                        "nodes", Map.of("condition", Map.of("x", 10, "y", 20, "width", 200, "height", 80)),
                        "minimap", Map.of("visible", true),
                        "viewport", Map.of("x", 0, "y", 0, "zoom", 1)
                ),
                Map.of("stale", true), "sha256:" + "1".repeat(64), "first description",
                Instant.parse("2026-08-30T01:00:00Z")
        );
        WorkflowTemplate second = template(
                999L, 22L, 202L, "flow-b", "Renamed flow", WorkflowFlowMode.GRAPH, 8,
                WorkflowTemplateStatus.PUBLISHED, "scope", List.of(conditionNode(providerPlan(), Map.of(), Map.of())),
                Map.of("strict", true), Map.of("value", "input.value"), Map.of("max", 10),
                Map.of(
                        "nodes", Map.of("condition", Map.of("x", 900, "y", 800, "width", 300, "height", 120)),
                        "minimap", Map.of("visible", false),
                        "viewport", Map.of("x", 500, "y", 600, "zoom", new BigDecimal("0.25"))
                ),
                Map.of("differentCompiled", true), "sha256:" + "2".repeat(64), "other description",
                Instant.parse("2026-08-31T01:00:00Z")
        );

        assertThat(hasher.authoringDigest(first)).isEqualTo(hasher.authoringDigest(second));
    }

    @Test
    void canonicalizesObjectOrderAndExactFiniteNumbersButKeepsListOrder() {
        Map<String, Object> firstConfig = new LinkedHashMap<>();
        firstConfig.put("b", new BigDecimal("1.00"));
        firstConfig.put("a", List.of("first", "second"));
        Map<String, Object> secondConfig = new LinkedHashMap<>();
        secondConfig.put("a", List.of("first", "second"));
        secondConfig.put("b", 1);
        WorkflowTemplate first = semanticTemplate(firstConfig);
        WorkflowTemplate same = semanticTemplate(secondConfig);
        WorkflowTemplate sameDouble = semanticTemplate(Map.of(
                "a", List.of("first", "second"),
                "b", 1.0D
        ));
        WorkflowTemplate reorderedList = semanticTemplate(Map.of(
                "a", List.of("second", "first"),
                "b", new BigDecimal("1.0")
        ));

        assertThat(hasher.authoringDigest(first)).isEqualTo(hasher.authoringDigest(same));
        assertThat(hasher.authoringDigest(first)).isEqualTo(hasher.authoringDigest(sameDouble));
        assertThat(hasher.authoringDigest(first)).isNotEqualTo(hasher.authoringDigest(reorderedList));

        Map<String, Object> firstRelease = rawRelease(
                Map.of("b", new BigDecimal("1.00"), "a", List.of("first", "second"))
        );
        Map<String, Object> sameRelease = rawRelease(
                new LinkedHashMap<>(Map.of("a", List.of("first", "second"), "b", 1L))
        );
        Map<String, Object> sameDoubleRelease = rawRelease(
                Map.of("a", List.of("first", "second"), "b", 1.0D)
        );
        Map<String, Object> reorderedRelease = rawRelease(
                Map.of("a", List.of("second", "first"), "b", 1)
        );

        assertThat(hasher.releaseHash(AUTHORING_DIGEST, firstRelease))
                .isEqualTo(hasher.releaseHash(AUTHORING_DIGEST, sameRelease));
        assertThat(hasher.releaseHash(AUTHORING_DIGEST, firstRelease))
                .isEqualTo(hasher.releaseHash(AUTHORING_DIGEST, sameDoubleRelease));
        assertThat(hasher.releaseHash(AUTHORING_DIGEST, firstRelease))
                .isNotEqualTo(hasher.releaseHash(AUTHORING_DIGEST, reorderedRelease));

        assertThat(hasher.releaseHash(
                AUTHORING_DIGEST,
                rawRelease(Map.of("value", new BigDecimal("1E+3")))
        )).isEqualTo(hasher.releaseHash(
                AUTHORING_DIGEST,
                rawRelease(Map.of("value", new BigDecimal("1000.00")))
        ));
    }

    @Test
    @SuppressWarnings("deprecation")
    void canonicalHashesIgnoreAllInjectedObjectMapperSerializationConfiguration() {
        Map<String, Object> semanticContent = Map.of(
                "ascii", "plain-text",
                "supplementary", "paired-\uD83D\uDE00",
                "exponent", new BigDecimal("1E+20"),
                "trailingZero", new BigDecimal("12.3400")
        );
        WorkflowTemplate template = semanticTemplate(semanticContent);
        Map<String, Object> release = rawRelease(semanticContent);

        ObjectMapper configuredMapper = JsonMapper.builder()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();
        List<ObjectMapper> mappers = List.of(
                new tools.jackson.databind.json.JsonMapper(),
                JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build(),
                JsonMapper.builder().enable(tools.jackson.core.StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN).build(),
                configuredMapper
        );

        List<String> authoringDigests = mappers.stream()
                .map(mapper -> new WorkflowTemplateContentHasher(mapper).authoringDigest(template))
                .toList();
        List<String> releaseHashes = mappers.stream()
                .map(mapper -> new WorkflowTemplateContentHasher(mapper).releaseHash(AUTHORING_DIGEST, release))
                .toList();

        assertThat(authoringDigests).containsOnly(authoringDigests.getFirst());
        assertThat(releaseHashes).containsOnly(releaseHashes.getFirst());
    }

    @Test
    void canonicalHashingRejectsUnpairedUtf16SurrogatesInKeysAndValues() {
        String questionHash = hasher.releaseHash(
                AUTHORING_DIGEST,
                rawRelease(Map.of("businessValue", "?"))
        );
        String supplementaryHash = hasher.releaseHash(
                AUTHORING_DIGEST,
                rawRelease(Map.of("businessValue", "paired-\uD83D\uDE00"))
        );

        assertThat(questionHash).startsWith("sha256:");
        assertThat(supplementaryHash).startsWith("sha256:");
        for (String unpaired : List.of("\uD800", "\uDC00")) {
            assertThatThrownBy(() -> hasher.releaseHash(
                    AUTHORING_DIGEST,
                    rawRelease(Map.of("businessValue", unpaired))
            )).as("value " + Integer.toHexString(unpaired.charAt(0)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> hasher.releaseHash(
                    AUTHORING_DIGEST,
                    rawRelease(Map.of(unpaired, "businessValue"))
            )).as("key " + Integer.toHexString(unpaired.charAt(0)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void workflowTemplateStillSnapshotsSupportedJsonValuesAfterBoundaryHardening() {
        List<Object> nestedValues = new ArrayList<>();
        nestedValues.add(null);
        nestedValues.add(true);
        nestedValues.add((byte) 1);
        nestedValues.add((short) 2);
        nestedValues.add(3);
        nestedValues.add(4L);
        nestedValues.add(new BigInteger("5"));
        nestedValues.add(new BigDecimal("6.00"));
        nestedValues.add(7.0F);
        nestedValues.add(8.0D);
        nestedValues.add("kept");
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("values", nestedValues);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("nested", nested);

        WorkflowTemplate template = semanticTemplate(config);
        nestedValues.set(10, "mutated");
        nested.put("added", true);
        config.put("added", true);

        Map<String, Object> storedNested = objectMap(template.templateConfig().get("nested"));
        assertThat(template.templateConfig()).doesNotContainKey("added");
        assertThat(storedNested).doesNotContainKey("added");
        assertThat(objectList(storedNested.get("values")))
                .containsExactly(null, true, (byte) 1, (short) 2, 3, 4L, new BigInteger("5"),
                        new BigDecimal("6.00"), 7.0F, 8.0D, "kept");
        assertThatThrownBy(() -> template.templateConfig().put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(hasher.authoringDigest(template)).startsWith("sha256:");
    }

    @Test
    void workflowNodeTemplateKeepsLegacyInstantConfigLeaf() {
        Instant deadline = Instant.parse("2026-09-01T00:00:00Z");

        WorkflowNodeTemplate node = new WorkflowNodeTemplate(
                "approval",
                "Approval",
                WorkflowNodeType.APPROVAL,
                WorkflowOwnerType.PLATFORM,
                "workflow.approval",
                10,
                true,
                Map.of(),
                Map.of(),
                Map.of("deadlineAt", deadline),
                Map.of()
        );

        assertThat(node.config()).containsEntry("deadlineAt", deadline);
        assertThatThrownBy(() -> node.config().put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void releaseHashCoversEveryCompiledExecutionPlanDigestGraphAndInputMapping() {
        Map<String, Object> baselinePlan = providerPlan();
        Map<String, Object> baseline = rawRelease(baselinePlan);
        String baselineHash = hasher.releaseHash(AUTHORING_DIGEST, baseline);

        for (String field : List.of(
                "providerCode",
                "providerContractVersion",
                "dialectVersion",
                "engineArtifactVersion",
                "securityProfileVersion",
                "normalizedExpressionDigest",
                "functionRegistryDigest",
                "contextSchemaDigest",
                "policyDigest",
                "sourceDigest",
                "source"
        )) {
            Map<String, Object> changedPlan = new LinkedHashMap<>(baselinePlan);
            changedPlan.put(field, field.endsWith("Digest") ? digest('f') : "changed-" + field);
            assertThat(hasher.releaseHash(AUTHORING_DIGEST, rawRelease(changedPlan)))
                    .as(field)
                    .isNotEqualTo(baselineHash);
        }

        Map<String, Object> changedGraph = new LinkedHashMap<>(baseline);
        changedGraph.put("graph", Map.of("graphDigest", digest('7')));
        assertThat(hasher.releaseHash(AUTHORING_DIGEST, changedGraph)).isNotEqualTo(baselineHash);

        Map<String, Object> changedMapping = new LinkedHashMap<>(baseline);
        changedMapping.put("edgeInputMappings", Map.of("condition_yes", Map.of("risk", "input.score")));
        assertThat(hasher.releaseHash(AUTHORING_DIGEST, changedMapping)).isNotEqualTo(baselineHash);
    }

    @Test
    void releaseHashRejectsAnAuthoringDigestThatDisagreesWithRawReleaseMetadata() {
        assertThatThrownBy(() -> hasher.releaseHash(digest('b'), rawRelease(providerPlan())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preparedReleaseAcceptsOnlyPositiveAppOrTenantScopeAndValidDigests() {
        Map<String, Object> payload = rawRelease(Map.of("plan", "safe"));
        CompiledWorkflowRelease compiled = new CompiledWorkflowRelease(
                payload,
                hasher.releaseHash(AUTHORING_DIGEST, payload)
        );

        PreparedWorkflowTemplateRelease appRelease = new PreparedWorkflowTemplateRelease(1L, 11L, null, "flow", 1, AUTHORING_DIGEST, AUTHORING_DIGEST, compiled);
        PreparedWorkflowTemplateRelease tenantRelease = new PreparedWorkflowTemplateRelease(2L, 11L, 101L, "flow", 2, AUTHORING_DIGEST, AUTHORING_DIGEST, compiled);

        assertThat(appRelease.tenantId()).isNull();
        assertThat(tenantRelease.tenantId()).isEqualTo(101L);
        assertInvalidPrepared(null, 11L, null, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(0L, 11L, null, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, null, null, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 0L, null, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 11L, 0L, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 11L, -1L, "flow", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 11L, null, " ", 1, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 11L, null, "flow", 0, AUTHORING_DIGEST, compiled);
        assertInvalidPrepared(1L, 11L, null, "flow", 1, "", compiled);
        assertInvalidPrepared(1L, 11L, null, "flow", 1, "sha256:ABC", compiled);
        assertInvalidPrepared(1L, 11L, null, "flow", 1, AUTHORING_DIGEST, null);
    }

    @Test
    void preparedReleaseRejectsAuthoringDigestThatDisagreesWithCompiledReleaseMetadata() {
        Map<String, Object> payload = rawRelease(Map.of("plan", "safe"));
        CompiledWorkflowRelease compiled = new CompiledWorkflowRelease(
                payload,
                hasher.releaseHash(AUTHORING_DIGEST, payload)
        );

        assertThatThrownBy(() -> new PreparedWorkflowTemplateRelease(1L, 11L, null, "flow", 1, digest('b'), AUTHORING_DIGEST, compiled)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("compiledRelease.compiledPayload.release.authoringDigest");
    }

    private void assertInvalidPrepared(
            Long templateId,
            Long appId,
            Long tenantId,
            String flowCode,
            int version,
            String authoringDigest,
            CompiledWorkflowRelease compiledRelease
    ) {
        assertThatThrownBy(() -> new PreparedWorkflowTemplateRelease(templateId, appId, tenantId, flowCode, version, authoringDigest, AUTHORING_DIGEST, compiledRelease)).isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
    }

    private WorkflowTemplate semanticTemplate(Map<String, Object> templateConfig) {
        return template(
                1L, 11L, null, "semantic", "Semantic", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, "scope", List.of(conditionNode(providerPlan(), Map.of(), Map.of())),
                templateConfig, Map.of("value", "input.value"), Map.of("max", 10), Map.of(),
                Map.of(), null, null, null
        );
    }

    private WorkflowTemplate copy(
            WorkflowTemplate source,
            WorkflowFlowMode flowMode,
            String serviceScope,
            List<WorkflowNodeTemplate> nodes,
            Map<String, Object> templateConfig,
            WorkflowGraphDefinition graphDefinition
    ) {
        return new WorkflowTemplate(
                source.id(), source.appId(), source.tenantId(), source.flowCode(), source.flowName(), flowMode,
                source.version(), source.status(), serviceScope, nodes, templateConfig, graphDefinition,
                source.compiledPayload(), source.contentHash(), source.description(), source.publishedAt()
        , source.audit());
    }

    private WorkflowTemplate template(
            Long id,
            Long appId,
            Long tenantId,
            String flowCode,
            String flowName,
            WorkflowFlowMode flowMode,
            int version,
            WorkflowTemplateStatus status,
            String serviceScope,
            List<WorkflowNodeTemplate> nodes,
            Map<String, Object> templateConfig,
            Map<String, Object> inputMapping,
            Map<String, Object> limits,
            Map<String, Object> designerPayload,
            Map<String, Object> compiledPayload,
            String contentHash,
            String description,
            Instant publishedAt
    ) {
        return new WorkflowTemplate(
                id, appId, tenantId, flowCode, flowName, flowMode, version, status, serviceScope, nodes,
                templateConfig, graph(inputMapping, limits, designerPayload), compiledPayload, contentHash,
                description, publishedAt
        , io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateContentHasherTest"), java.time.Instant.EPOCH));
    }

    private WorkflowGraphDefinition graph(
            Map<String, Object> inputMapping,
            Map<String, Object> limits,
            Map<String, Object> designerPayload
    ) {
        return new WorkflowGraphDefinition(
                List.of(new WorkflowGraphEdge("condition_yes", "condition", "yes", "end", inputMapping)),
                limits,
                designerPayload
        );
    }

    private WorkflowNodeTemplate conditionNode(
            Map<String, Object> config,
            Map<String, Object> actionSchema,
            Map<String, Object> extension
    ) {
        return new WorkflowNodeTemplate(
                "condition", "Condition", WorkflowNodeType.CONDITION, WorkflowOwnerType.PLATFORM,
                "workflow.condition", 10, true, Map.of("defaultPort", "yes"), actionSchema, config, extension
        );
    }

    private Map<String, Object> providerPlan() {
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("providerCode", "AVIATOR");
        plan.put("providerContractVersion", "1");
        plan.put("dialectVersion", "SAFE_V1");
        plan.put("engineArtifactVersion", "5.4.4");
        plan.put("securityProfileVersion", "AVIATOR_SAFE_V1");
        plan.put("normalizedExpressionDigest", digest('1'));
        plan.put("functionRegistryDigest", digest('2'));
        plan.put("contextSchemaDigest", digest('3'));
        plan.put("policyDigest", digest('4'));
        plan.put("sourceDigest", digest('5'));
        plan.put("source", "input.risk == 'HIGH'");
        return plan;
    }

    private Map<String, Object> rawRelease(Map<String, Object> condition) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("graph", Map.of("graphDigest", digest('6')));
        raw.put("conditions", Map.of("condition", condition));
        raw.put("edgeInputMappings", Map.of("condition_yes", Map.of("risk", "input.risk")));
        raw.put("release", Map.of("authoringDigest", AUTHORING_DIGEST));
        return raw;
    }

    private String digest(char value) {
        return "sha256:" + String.valueOf(value).repeat(64);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> objectMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Object> objectList(Object value) {
        return (List<Object>) value;
    }
}
