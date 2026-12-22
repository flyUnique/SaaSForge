package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Catalog;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.ClassificationNamespace;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Envelope;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.EnvelopeVersion;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Fact;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.ProducerBinding;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.ReducerBinding;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.RegisteredProducer;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.runtime.WorkflowLoopReduceContext;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducer;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataContractSourcesTest {
    private static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);
    private static final Protection SENSITIVE = new Protection(WorkflowDataClassification.SENSITIVE, false, false);
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void producerBindingHasIndependentCanonicalBytesAndAllIdentityFieldsAffectItsId() throws Exception {
        ProducerBinding baseline = producer(11L, null, 31L, 41L, "tool", 1, "a".repeat(64));
        String canonical = "{\"appId\":\"11\",\"bindingVersion\":1,\"code\":\"tool\",\"contentHash\":\""
                + "a".repeat(64) + "\",\"family\":\"AGENT_CAPABILITY\",\"resourceId\":\"31\","
                + "\"resourceVersionId\":\"41\",\"tenantId\":null,\"version\":1}";
        assertThat(HASHER.canonicalJsonBytes(baseline.canonicalValue())).isEqualTo(canonical.getBytes(StandardCharsets.UTF_8));
        assertThat(WorkflowDataContractSources.producerBindingId(baseline, HASHER)).isEqualTo(sha(canonical));
        for (ProducerBinding change : List.of(
                producer(12L, null, 31L, 41L, "tool", 1, "a".repeat(64)),
                producer(11L, 21L, 31L, 41L, "tool", 1, "a".repeat(64)),
                producer(11L, 22L, 31L, 41L, "tool", 1, "a".repeat(64)),
                producer(11L, null, 32L, 41L, "tool", 1, "a".repeat(64)),
                producer(11L, null, 31L, 42L, "tool", 1, "a".repeat(64)),
                producer(11L, null, 31L, 41L, "tool ", 1, "a".repeat(64)),
                producer(11L, null, 31L, 41L, "tool", 2, "a".repeat(64)),
                producer(11L, null, 31L, 41L, "tool", 1, "b".repeat(64)))) {
            assertThat(WorkflowDataContractSources.producerBindingId(change, HASHER))
                    .isNotEqualTo(WorkflowDataContractSources.producerBindingId(baseline, HASHER));
        }
        assertThatThrownBy(() -> baseline.canonicalValue().put("appId", "99"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void bindingTextIdsAndHashesRejectInvalidValuesWithoutRetainingRawContent() {
        for (Long invalid : new Long[]{null, 0L, -1L}) {
            assertThatThrownBy(() -> producer(invalid, null, 31L, 41L, "tool", 1, "a".repeat(64)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> producer(11L, null, invalid, 41L, "tool", 1, "a".repeat(64)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> producer(11L, null, 31L, invalid, "tool", 1, "a".repeat(64)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String invalid : new String[]{null, "", " ", "\ud800private", "中".repeat(86)}) {
            assertThatThrownBy(() -> producer(11L, null, 31L, 41L, invalid, 1, "a".repeat(64)))
                    .isInstanceOf(IllegalArgumentException.class).hasCause(null)
                    .satisfies(error -> assertThat(error.getMessage()).doesNotContain("private"));
        }
        for (String hash : new String[]{null, DIGEST, "A".repeat(64), "a".repeat(63)}) {
            assertThatThrownBy(() -> producer(11L, null, 31L, 41L, "tool", 1, hash))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> producer(11L, 0L, 31L, 41L, "tool", 1, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> producer(11L, null, 31L, 41L, "tool", 0, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(producer(11L, null, 31L, 41L, "中".repeat(85) + "x", 1, "a".repeat(64)).code())
                .hasSize(86);
    }

    @Test
    void factGrammarKeepsOriginalLabelsAndExactlyOneBindingWithExplicitNull() throws Exception {
        Envelope envelope = new Envelope("客户:done", EnvelopeVersion.JOIN_SUMMARY_V1);
        String canonical = "{\"envelopeVersion\":\"JOIN_SUMMARY_V1\",\"kind\":\"WORKFLOW_ENVELOPE\",\"nodeKey\":\"客户:done\"}";
        assertThat(WorkflowDataContractSources.factId(envelope, HASHER)).isEqualTo(sha(canonical));
        for (ClassificationNamespace namespace : ClassificationNamespace.values()) {
            List<String> labels = namespace == ClassificationNamespace.AGENT
                    ? List.of("PUBLIC", "INTERNAL", "CONFIDENTIAL", "RESTRICTED")
                    : List.of("NORMAL", "PERSONAL", "SENSITIVE", "RESTRICTED");
            for (String label : labels) {
                RegisteredProducer fact = new RegisteredProducer("source", DIGEST, null, namespace, label);
                assertThat(fact.canonicalValue()).containsEntry("sourceLabel", label).containsEntry("reducerBindingId", null);
                assertThat(fact.canonicalValue().keySet()).hasSize(6);
            }
        }
        for (String label : new String[]{null, "public", "NORMAL", "unknown-private"}) {
            assertThatThrownBy(() -> new RegisteredProducer("source", DIGEST, null, ClassificationNamespace.AGENT, label))
                    .isInstanceOf(IllegalArgumentException.class).hasCause(null);
        }
        assertThatThrownBy(() -> new RegisteredProducer("source", null, null, ClassificationNamespace.AGENT, "PUBLIC"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegisteredProducer("source", DIGEST, DIGEST, ClassificationNamespace.AGENT, "PUBLIC"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegisteredProducer("source", DIGEST, null, null, "PUBLIC"))
                .isInstanceOf(IllegalArgumentException.class);
        for (String key : new String[]{null, "", " ", "bad\ud800"}) {
            assertThatThrownBy(() -> new Envelope(key, EnvelopeVersion.TOOL_RESULT_V1)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new Envelope("source", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowDataContractSources.CallerInput(null)).isInstanceOf(IllegalArgumentException.class);
        var caller = new WorkflowStartInputContractAttestor.CallerInputSourceFact("start", DIGEST);
        assertThat(new WorkflowDataContractSources.CallerInput(caller).canonicalValue()).isEqualTo(caller.canonicalValue());
    }

    @Test
    void catalogChecksContentIdsExactBindingClosureAndImmutableSortedCopies() {
        ProducerBinding binding = producer(11L, null, 31L, 41L, "tool", 1, "a".repeat(64));
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, HASHER);
        Fact first = new RegisteredProducer("source", bindingId, null, ClassificationNamespace.AGENT, "PUBLIC");
        Fact second = new Envelope("source", EnvelopeVersion.TOOL_RESULT_V1);
        String firstId = WorkflowDataContractSources.factId(first, HASHER);
        String secondId = WorkflowDataContractSources.factId(second, HASHER);
        Map<String, Fact> facts = new LinkedHashMap<>();
        facts.put(secondId, second); facts.put(firstId, first);
        Catalog catalog = new Catalog(facts, Map.of(bindingId, binding), Map.of());
        facts.clear();
        assertThat(catalog.sourceFacts().keySet()).containsExactlyElementsOf(List.of(firstId, secondId).stream().sorted().toList());
        assertThat(catalog.canonicalValue().keySet()).containsExactly("producerBindings", "reducerBindings", "sourceFacts");
        assertThatThrownBy(() -> catalog.sourceFacts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new Catalog(Map.of(DIGEST, first), Map.of(bindingId, binding), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Catalog(Map.of(firstId, first), Map.of(), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Catalog(Map.of(), Map.of(bindingId, binding), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Catalog(Map.of(firstId, first), Map.of(DIGEST, binding), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new Catalog(Map.of(), Map.of(), Map.of()).sourceFacts()).isEmpty();
    }

    @Test
    void reducerBindingUsesFrozenRealEntryWithoutRecollectingDeclarationOrExecutingReducer() {
        AtomicInteger declarations = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        ObjectShape output = object(NORMAL, List.of(), Map.of("sum", property(number())));
        ObjectShape iteration = object(NORMAL, List.of(), Map.of("iterationNo", property(number()),
                "nodeOutputs", property(object(NORMAL, List.of(), Map.of("body:node", new Property(false, output))))));
        WorkflowLoopReducerContract declaration = new WorkflowLoopReducerContract("sum", "v1", DIGEST,
                output, iteration, WorkflowDataLimits.nativeMaximums());
        WorkflowLoopReducer reducer = new WorkflowLoopReducer() {
            @Override public WorkflowLoopReducerContract outputContract() {
                declarations.incrementAndGet(); return declaration;
            }
            @Override public Map<String, Object> reduce(WorkflowLoopReduceContext context) {
                executions.incrementAndGet(); return Map.of("sum", 7);
            }
        };
        var entry = WorkflowLoopReducerRegistry.from(Map.of("sum", reducer)).findDeclared("sum").orElseThrow();
        ReducerBinding binding = ReducerBinding.from(entry);
        assertThat(binding.declaration()).isSameAs(declaration);
        assertThat(binding.canonicalValue()).containsEntry("family", "WORKFLOW_LOOP_REDUCER")
                .containsEntry("bindingVersion", 1).containsEntry("outputShapeDigest", entry.outputShapeDigest())
                .containsEntry("acceptedIterationShapeDigest", entry.acceptedIterationShapeDigest());
        assertThat(binding.canonicalValue().keySet()).containsExactlyInAnyOrder("family", "bindingVersion", "reducerKey",
                "declarationVersion", "contentHash", "outputShape", "acceptedIterationShape", "limits",
                "outputShapeDigest", "acceptedIterationShapeDigest");
        assertThatThrownBy(() -> new ReducerBinding(declaration, DIGEST, entry.acceptedIterationShapeDigest()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReducerBinding(declaration, entry.outputShapeDigest(), DIGEST))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(declarations).hasValue(1);
        assertThat(executions).hasValue(0);
    }

    @Test
    void outputResponseRetainsPublicEnvelopeSiblingsWithoutWashingProtectedProducerDescendants() {
        ProducerBinding binding = producer(11L, null, 31L, 41L, "tool", 1, "a".repeat(64));
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, HASHER);
        Fact producer = new RegisteredProducer("source", bindingId, null, ClassificationNamespace.AGENT, "INTERNAL");
        Fact envelope = new Envelope("source", EnvelopeVersion.TOOL_RESULT_V1);
        String producerId = WorkflowDataContractSources.factId(producer, HASHER);
        String envelopeId = WorkflowDataContractSources.factId(envelope, HASHER);
        Catalog catalog = new Catalog(Map.of(producerId, producer, envelopeId, envelope), Map.of(bindingId, binding), Map.of());
        ObjectShape payload = object(SENSITIVE, List.of(producerId), Map.of("hidden:key", property(number())));
        ObjectShape root = object(NORMAL, List.of(envelopeId), Map.of("output", property(payload), "count", property(number())));
        Map<String, ObjectShape> ports = new LinkedHashMap<>(Map.of("success", root));
        WorkflowNodeOutputContract response = new WorkflowNodeOutputContract(binding, catalog, root, ports, WorkflowDataLimits.nativeMaximums());
        ports.clear();
        assertThat(response.outputShapesByPort()).containsOnlyKeys("success");
        assertThat(WorkflowValueShapeProjection.scalarFields(response.executionOutputShape()))
                .containsExactly(new WorkflowDataField("count", WorkflowDataType.NUMBER, null, true, false,
                        WorkflowDataClassification.NORMAL, true, true));
        assertThatThrownBy(() -> response.outputShapesByPort().clear()).isInstanceOf(UnsupportedOperationException.class);
        ObjectShape washed = object(NORMAL, List.of(envelopeId), Map.of("output", property(object(NORMAL, List.of(producerId),
                Map.of("hidden:key", property(number()))))));
        assertThatThrownBy(() -> new WorkflowNodeOutputContract(binding, catalog, washed, Map.of(), WorkflowDataLimits.nativeMaximums()))
                .isInstanceOf(IllegalArgumentException.class);
        ObjectShape unknown = object(NORMAL, List.of(envelopeId), Map.of("output", property(payload),
                "hidden:key", property(new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of(DIGEST)))));
        assertThatThrownBy(() -> new WorkflowNodeOutputContract(binding, catalog, unknown, Map.of(), WorkflowDataLimits.nativeMaximums()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeOutputContract(binding, catalog, object(NORMAL, List.of(), Map.of()),
                Map.of(), WorkflowDataLimits.nativeMaximums())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void catalogFactLimitAccepts1024AndRejects1025BeforeUnboundedSnapshotWork() {
        Map<String, Fact> facts = new LinkedHashMap<>();
        for (int index = 0; index < 1024; index++) {
            Fact fact = new Envelope("node-" + index, EnvelopeVersion.JOIN_SUMMARY_V1);
            facts.put(WorkflowDataContractSources.factId(fact, HASHER), fact);
        }
        assertThat(new Catalog(facts, Map.of(), Map.of()).sourceFacts()).hasSize(1024);
        Fact extra = new Envelope("extra", EnvelopeVersion.JOIN_SUMMARY_V1);
        facts.put(WorkflowDataContractSources.factId(extra, HASHER), extra);
        assertThatThrownBy(() -> new Catalog(facts, Map.of(), Map.of())).isInstanceOf(WorkflowDataContractException.class)
                .extracting(error -> ((WorkflowDataContractException) error).code()).isEqualTo("WORKFLOW_DATA_CONTRACT_LIMIT");
    }

    private static ProducerBinding producer(Long app, Long tenant, Long resource, Long versionId, String code, int version, String hash) {
        return new ProducerBinding(app, tenant, resource, versionId, code, version, hash);
    }

    private static Scalar number() {
        return new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of());
    }

    private static Property property(WorkflowValueShape shape) { return new Property(true, shape); }

    private static ObjectShape object(Protection protection, List<String> facts, Map<String, Property> properties) {
        return new ObjectShape(false, protection, facts, properties);
    }

    private static String sha(String canonical) throws Exception {
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    }
}
