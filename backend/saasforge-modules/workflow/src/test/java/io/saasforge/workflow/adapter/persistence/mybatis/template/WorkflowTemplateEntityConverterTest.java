package io.saasforge.workflow.adapter.persistence.mybatis.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateEntityConverterTest {

    /** Keep the injected failure mapper through the converter's immutable Jackson 3 rebuild. */
    private abstract static class FailureMapper extends JsonMapper {
        @Override
        public Builder rebuild() {
            return new Builder(tokenStreamFactory()) {
                @Override
                public JsonMapper build() { return FailureMapper.this; }
            };
        }
    }

    private static final class TestDatabindException extends DatabindException {
        private TestDatabindException(String message, Throwable cause) {
            super((java.io.Closeable) null, message, cause);
        }
    }

    private static final String VALID_NODE = """
            [{"nodeKey":"x","nodeName":"X","nodeType":"FORM","ownerType":"PLATFORM","viewCode":"workflow.node","sortNo":1,"required":true,"nextRules":{},"actionSchema":{},"config":{},"extension":{}}]
            """;

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final WorkflowTemplateEntityConverter converter = new WorkflowTemplateEntityConverter(objectMapper, java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

    static Stream<Consumer<WorkflowTemplateEntity>> invalidStoredRows() {
        return Stream.of(
                e -> e.setNodesPayload("[HOSTILE"), e -> e.setConfigPayload("{HOSTILE"),
                e -> e.setGraphPayload("{HOSTILE"), e -> e.setCompiledPayload("{HOSTILE"),
                e -> e.setDesignerPayload("{HOSTILE"), e -> e.setNodesPayload("{}"),
                e -> e.setNodesPayload("null"), e -> e.setNodesPayload("[null]"),
                e -> e.setGraphPayload("{\"edges\":[null]}"),
                e -> e.setGraphPayload("{\"edges\":{}}"), e -> e.setGraphPayload("{\"limits\":[]}"),
                e -> e.setGraphPayload("{\"designerPayload\":[]}"), e -> e.setDesignerPayload("[]"),
                e -> e.setConfigPayload("[]"), e -> e.setCompiledPayload("[]"), e -> e.setGraphPayload("[]"),
                e -> e.setGraphPayload("{\"edges\":[{\"edgeKey\":null}]}"),
                e -> e.setStatus("HOSTILE"), e -> e.setStatus(null), e -> e.setFlowMode("HOSTILE"),
                e -> e.setAppId(null), e -> e.setAppId(0L), e -> e.setTenantId(-1L),
                e -> e.setVersion(-1), e -> e.setVersion(0), e -> e.setFlowCode(" "), e -> e.setFlowName(null),
                e -> e.setNodesPayload(VALID_NODE.replace("\"FORM\"", "\"HOSTILE\"")),
                e -> e.setNodesPayload(VALID_NODE.replace("\"PLATFORM\"", "\"HOSTILE-CODE\"")),
                e -> e.setNodesPayload(VALID_NODE.replace("\"config\":{}", "\"config\":[]")),
                e -> e.setNodesPayload(VALID_NODE.replace("\"nodeType\":\"FORM\",", "")
                        .replace("\"config\":{}", "\"config\":{\"nodeType\":\"HOSTILE\"}")));
    }

    @ParameterizedTest
    @MethodSource("invalidStoredRows")
    void knownInvalidStoredRowsProduceOnlySafeTypedFailure(Consumer<WorkflowTemplateEntity> corrupt) {
        var entity = currentEntity(null);
        corrupt.accept(entity);
        assertThatThrownBy(() -> converter.toDomain(entity))
                .isExactlyInstanceOf(StoredTemplateDataException.class)
                .hasMessage("Stored workflow template data is invalid")
                .hasNoCause().satisfies(failure -> {
                    assertThat(failure.getSuppressed()).isEmpty();
                    assertThat(failure.getStackTrace()).isEmpty();
                    assertThat(failure.toString()).doesNotContain("HOSTILE");
                });
    }

    static Stream<Throwable> unexpectedJacksonFailures() {
        return Stream.of(new IllegalStateException("HOSTILE", new RuntimeException("secret")),
                new ClassCastException("HOSTILE"), new UnsupportedOperationException("HOSTILE"), new AssertionError("HOSTILE"));
    }

    @ParameterizedTest
    @MethodSource("unexpectedJacksonFailures")
    void unexpectedReadFailuresAreNotMisclassifiedAsStoredData(Throwable sentinel) {
        var mapper = new FailureMapper() {
            @Override
            public <T> T readValue(String content, TypeReference<T> type) throws JacksonException {
                if (sentinel instanceof RuntimeException runtime) { throw runtime; }
                throw (Error) sentinel;
            }
        };
        var reader = new WorkflowTemplateEntityConverter(mapper, java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        assertThatThrownBy(() -> reader.toDomain(currentEntity(null))).isSameAs(sentinel);
    }

    @ParameterizedTest
    @MethodSource("unexpectedJacksonFailures")
    void unexpectedConversionFailuresAreNotMisclassifiedAsStoredData(Throwable sentinel) {
        var mapper = new FailureMapper() {
            @Override
            public <T> T convertValue(Object input, TypeReference<T> type) {
                if (sentinel instanceof RuntimeException runtime) { throw runtime; }
                throw (Error) sentinel;
            }
        };
        var reader = new WorkflowTemplateEntityConverter(mapper, java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        assertThatThrownBy(() -> reader.toDomain(currentEntity(null))).isSameAs(sentinel);
    }

    @Test
    void conversionPreservesStoredCreationModificationAndCounter() {
        var stored = currentEntity("{}");
        stored.setCreatedAt(Instant.parse("2000-01-01T00:00:00Z"));
        stored.setUpdatedAt(Instant.parse("2001-01-01T00:00:00Z"));
        stored.setVersionNo(5);
        var template = converter.toDomain(stored);
        var entity = converter.toEntity(template);
        assertThat(entity.getCreatedAt()).isEqualTo(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(entity.getUpdatedAt()).isEqualTo(Instant.parse("2001-01-01T00:00:00Z"));
        assertThat(entity.getVersionNo()).isEqualTo(5L);
    }

    @Test
    void rejectsMissingModeNodeTypeAndStandaloneDesignerInsteadOfApplyingLegacyDefaults() {
        var entity = currentEntity("{}");
        entity.setFlowMode(null);
        assertThatThrownBy(() -> converter.toDomain(entity)).isExactlyInstanceOf(StoredTemplateDataException.class);
        entity.setFlowMode("GRAPH");
        entity.setDesignerPayload(null);
        assertThatThrownBy(() -> converter.toDomain(entity)).isExactlyInstanceOf(StoredTemplateDataException.class);
        entity.setDesignerPayload("{}");
        entity.setNodesPayload(VALID_NODE.replace("\"nodeType\":\"FORM\",", ""));
        assertThatThrownBy(() -> converter.toDomain(entity)).isExactlyInstanceOf(StoredTemplateDataException.class);
    }

    @Test
    void rejectsDesignerInsideGraphEvenWhenStandaloneDesignerIsPresent() {
        var entity = currentEntity("{}");
        entity.setGraphPayload("{\"edges\":[],\"limits\":{},\"designerPayload\":{}}");
        assertThatThrownBy(() -> converter.toDomain(entity)).isExactlyInstanceOf(StoredTemplateDataException.class);
    }

    @Test
    void knownJacksonReadCauseAndSuppressedDataDoNotEscapeTypedFailure() {
        var cause = new RuntimeException("HOSTILE source");
        var malformed = new TestDatabindException("HOSTILE message", cause);
        malformed.addSuppressed(new RuntimeException("HOSTILE suppressed"));
        var mapper = new FailureMapper() {
            @Override
            public <T> T readValue(String content, TypeReference<T> type) throws JacksonException {
                throw malformed;
            }
        };
        assertThatThrownBy(() -> new WorkflowTemplateEntityConverter(mapper, java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC)).toDomain(currentEntity(null)))
                .isExactlyInstanceOf(StoredTemplateDataException.class).hasNoCause().satisfies(failure -> {
                    assertThat(failure.getSuppressed()).isEmpty();
                    assertThat(failure.getStackTrace()).isEmpty();
                    assertThat(failure.toString()).doesNotContain("HOSTILE");
                });
    }

    @Test
    void writerRetainsItsPreexistingExceptionAndCauseContract() {
        var malformed = new TestDatabindException("writer diagnostic", new RuntimeException("writer cause"));
        var mapper = new FailureMapper() {
            @Override
            public String writeValueAsString(Object input) throws JacksonException { throw malformed; }
        };
        var writer = new WorkflowTemplateEntityConverter(mapper, java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        var template = converter.toDomain(currentEntity(null));
        assertThatThrownBy(() -> writer.toEntity(template)).isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Failed to serialize workflow template payload").hasCause(malformed);
    }




    @Test
    void preservesPreciseDecimalsAndJsonNullsAcrossEveryPayloadBoundary() throws Exception {
        WorkflowTemplateEntity entity = currentEntity(null);
        entity.setNodesPayload("""
                [{"nodeKey":"precision","nodeName":"Precision","nodeType":"FORM","ownerType":"PLATFORM","viewCode":"precision","sortNo":1,"required":true,"nextRules":{"precise":1234567890.123456789012345678901234567890,"nullable":null},"actionSchema":{"precise":1234567890.123456789012345678901234567890,"nullable":null},"config":{"precise":1234567890.123456789012345678901234567890,"nullable":null},"extension":{"precise":1234567890.123456789012345678901234567890,"nullable":null}}]
                """);
        entity.setConfigPayload("""
                {"precise":1234567890.123456789012345678901234567890,"nullable":null,"nested":[1234567890.123456789012345678901234567890,null]}
                """);
        entity.setGraphPayload("""
                {"edges":[{"edgeKey":"precision_edge","sourceNodeKey":"precision","sourcePort":"ok","targetNodeKey":"end","inputMapping":{"precise":1234567890.123456789012345678901234567890,"nullable":null}}],"limits":{"precise":1234567890.123456789012345678901234567890,"nullable":null}}
                """);
        entity.setDesignerPayload("""
                {"precise":1234567890.123456789012345678901234567890,"nullable":null}
                """);
        entity.setCompiledPayload("""
                {"precise":1234567890.123456789012345678901234567890,"nullable":null}
                """);
        AtomicReference<WorkflowTemplate> restoredReference = new AtomicReference<>();

        assertThatCode(() -> restoredReference.set(converter.toDomain(entity))).doesNotThrowAnyException();
        WorkflowTemplate restored = restoredReference.get();
        WorkflowNodeTemplate node = restored.nodes().getFirst();
        assertPreciseNullableMap(node.nextRules());
        assertPreciseNullableMap(node.actionSchema());
        assertPreciseNullableMap(node.config());
        assertPreciseNullableMap(node.extension());
        assertPreciseNullableMap(restored.templateConfig());
        assertPreciseNullableMap(restored.graphDefinition().edges().getFirst().inputMapping());
        assertPreciseNullableMap(restored.graphDefinition().limits());
        assertPreciseNullableMap(restored.graphDefinition().designerPayload());
        assertPreciseNullableMap(restored.compiledPayload());
        assertThat(objectList(restored.templateConfig().get("nested")))
                .containsExactly(new BigDecimal("1234567890.123456789012345678901234567890"), null);
        assertThatThrownBy(() -> objectList(restored.templateConfig().get("nested")).add("mutated"))
                .isInstanceOf(UnsupportedOperationException.class);

        WorkflowTemplateEntity reencoded = converter.toEntity(restored);
        assertJsonStructureEquals(entity.getNodesPayload(), reencoded.getNodesPayload());
        assertJsonStructureEquals(entity.getConfigPayload(), reencoded.getConfigPayload());
        assertJsonStructureEquals(entity.getGraphPayload(), reencoded.getGraphPayload());
        assertJsonStructureEquals(entity.getDesignerPayload(), reencoded.getDesignerPayload());
        assertJsonStructureEquals(entity.getCompiledPayload(), reencoded.getCompiledPayload());
    }

    @Test
    void roundTripsAllExecutionAndDesignerPayloads() throws Exception {
        WorkflowTemplateEntity entity = new WorkflowTemplateEntity();
        entity.setCreatedByType("SYSTEM");
        entity.setCreatedById(null);
        entity.setCreatedExecutionReference("fixture:WorkflowTemplateEntityConverterTest");
        entity.setCreatedAt(java.time.Instant.EPOCH);
        entity.setUpdatedByType("SYSTEM");
        entity.setUpdatedById(null);
        entity.setUpdatedExecutionReference("fixture:WorkflowTemplateEntityConverterTest");
        entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setDesignerPayload("{}");
        entity.setConfigPayload("{}");
        entity.setCompiledPayload("{}");
        entity.setGraphPayload("{\"edges\":[],\"limits\":{}}");
        entity.setNodesPayload("[]");
        entity.setFlowMode("GRAPH");
        entity.setId(9001L);
        entity.setAppId(11L);
        entity.setTenantId(101L);
        entity.setFlowCode("risk_review");
        entity.setFlowName("Risk review");
        entity.setFlowMode("GRAPH");
        entity.setVersion(7);
        entity.setStatus(WorkflowTemplateStatus.PUBLISHED.name());
        entity.setServiceScope("company-onboarding");
        entity.setNodesPayload("""
                [{"nodeKey":"risk","nodeName":"Risk","nodeType":"CONDITION","ownerType":"PLATFORM","viewCode":"workflow.condition","sortNo":10,"required":true,"nextRules":{"unknown":{"steps":[1,{"keep":true}]}},"actionSchema":{"actions":["route"]},"config":{"condition":{"legacy":false},"unknownNested":{"items":["a",{"b":2}]}},"extension":{"wire":{"port":"manual"}}}]
                """);
        entity.setConfigPayload("""
                {"unknownRoot":{"modes":["strict",{"fallback":true}]},"nullable":null}
                """);
        entity.setGraphPayload("""
                {"edges":[{"edgeKey":"risk_manual","sourceNodeKey":"risk","sourcePort":"manual","targetNodeKey":"end","inputMapping":{"risk":{"path":"$.risk","fallbacks":[1,2]}}}],"limits":{"budget":{"maxNodes":20,"unknown":["keep"]}}}
                """);
        entity.setCompiledPayload("""
                {"schemaVersion":1,"conditions":{"risk":{"rules":[{"digest":"sha256:abc","unknown":{"keep":[1,2,3]}}]}}}
                """);
        entity.setDesignerPayload("""
                {"nodes":{"risk":{"x":980,"y":760,"unknown":["keep"]}},"viewport":{"zoom":0.8}}
                """);
        entity.setContentHash("sha256:release-content");
        entity.setDescription("Published risk routing template");
        entity.setPublishedAt(Instant.parse("2026-08-30T10:15:30Z"));

        WorkflowTemplate restored = converter.toDomain(entity);
        WorkflowTemplateEntity reencoded = converter.toEntity(restored);

        assertThat(restored.id()).isEqualTo(9001L);
        assertThat(restored.serviceScope()).isEqualTo("company-onboarding");
        assertThat(restored.contentHash()).isEqualTo("sha256:release-content");
        assertThat(restored.description()).isEqualTo("Published risk routing template");
        assertThat(restored.graphDefinition().designerPayload())
                .containsEntry("viewport", Map.of("zoom", new BigDecimal("0.8")));
        assertThat(reencoded.getId()).isEqualTo(entity.getId());
        assertThat(reencoded.getAppId()).isEqualTo(entity.getAppId());
        assertThat(reencoded.getTenantId()).isEqualTo(entity.getTenantId());
        assertThat(reencoded.getServiceScope()).isEqualTo(entity.getServiceScope());
        assertThat(reencoded.getContentHash()).isEqualTo(entity.getContentHash());
        assertThat(reencoded.getDescription()).isEqualTo(entity.getDescription());
        assertJsonStructureEquals(entity.getNodesPayload(), reencoded.getNodesPayload());
        assertJsonStructureEquals(entity.getConfigPayload(), reencoded.getConfigPayload());
        assertJsonStructureEquals(entity.getGraphPayload(), reencoded.getGraphPayload());
        assertJsonStructureEquals(entity.getCompiledPayload(), reencoded.getCompiledPayload());
        assertJsonStructureEquals(entity.getDesignerPayload(), reencoded.getDesignerPayload());

        assertThatThrownBy(() -> restored.templateConfig().put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.templateConfig().get("unknownRoot")).put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectList(objectMap(restored.templateConfig().get("unknownRoot")).get("modes"))
                .add("mutated"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.nodes().getFirst().config().get("unknownNested"))
                .put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.graphDefinition().designerPayload().get("nodes"))
                .put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.graphDefinition().edges().getFirst().inputMapping().get("risk"))
                .put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.graphDefinition().limits().get("budget"))
                .put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(restored.compiledPayload().get("conditions")).put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @SuppressWarnings("deprecation")
    void doesNotCallAppSharedTemplateGlobal() {
        WorkflowTemplate shared = new WorkflowTemplate(null, 11L, null, "shared_flow", "Shared flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, Instant.parse("2026-08-30T10:15:30Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH));

        assertThat(shared.appShared()).isTrue();
        assertThat(shared.tenantOverride()).isFalse();
        assertThat(shared.appShared()).isTrue();
        assertThat(shared.tenantOverride()).isFalse();
        assertThatThrownBy(() -> new WorkflowTemplate(null, null, null, "invalid_flow", "Invalid flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH))).isInstanceOf(NullPointerException.class)
                .hasMessage("appId must not be null");
        assertThatThrownBy(() -> new WorkflowTemplate(null, 0L, null, "invalid_flow", "Invalid flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("appId must be positive");
    }

    @Test
    @SuppressWarnings("deprecation")
    void tenantOverrideUsesBothTrustedIdentifiers() {
        WorkflowTemplate override = new WorkflowTemplate(null, 11L, 101L, "tenant_flow", "Tenant flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, Instant.parse("2026-08-30T10:15:30Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH));

        assertThat(override.appShared()).isFalse();
        assertThat(override.tenantOverride()).isTrue();
        assertThat(override.appShared()).isFalse();
        assertThat(override.tenantOverride()).isTrue();
        assertThatThrownBy(() -> new WorkflowTemplate(null, 11L, -1L, "invalid_flow", "Invalid flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("tenantId must be positive when present");
    }

    @Test
    void convertsTemplateNodeDefinitionsToSingleTemplateEntityJson() {
        WorkflowTemplate template = new WorkflowTemplate(null, 2L, 2L, "company_registration_flow", "注册公司流程", WorkflowFlowMode.GRAPH, 3, WorkflowTemplateStatus.PUBLISHED, null, List.of(new WorkflowNodeTemplate("kyc", "KYC 认证", io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "kyc_form", 10, true, Map.of("mode", "sequence"), Map.of("actions", List.of("save_draft", "submit")), Map.of("customerVisible", true), Map.of("defaultBizType", "document_record"))), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, Instant.parse("2026-07-01T00:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH));

        WorkflowTemplateEntity entity = converter.toEntity(template);
        WorkflowTemplate restored = converter.toDomain(entity);

        assertThat(entity.getId()).isNull();
        assertThat(entity.getAppId()).isEqualTo(2L);
        assertThat(entity.getTenantId()).isEqualTo(2L);
        assertThat(entity.getFlowCode()).isEqualTo("company_registration_flow");
        assertThat(entity.getFlowMode()).isEqualTo("GRAPH");
        assertThat(entity.getStatus()).isEqualTo(WorkflowTemplateStatus.PUBLISHED.name());
        assertThat(entity.getNodesPayload()).contains("\"nodeKey\":\"kyc\"");
        assertThat(entity.getNodesPayload()).contains("\"actionSchema\"");
        assertThat(restored.appId()).isEqualTo(2L);
        assertThat(restored.tenantId()).isEqualTo(2L);
        assertThat(restored.flowCode()).isEqualTo(template.flowCode());
        assertThat(restored.flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
        assertThat(restored.version()).isEqualTo(3);
        assertThat(restored.nodes()).hasSize(1);
        assertThat(restored.nodes().getFirst().actionSchema()).containsEntry("actions", List.of("save_draft", "submit"));
        assertThat(restored.nodes().getFirst().config()).containsEntry("customerVisible", true);
        assertThat(restored.nodes().getFirst().extension()).containsEntry("defaultBizType", "document_record");
    }

    @Test
    void mapsGraphDefinitionPayload() {
        WorkflowTemplate template = new WorkflowTemplate(null, 1L, null, "agent_onboarding", "Agent Onboarding", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", 10),
                        node("end", 20)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(new WorkflowGraphEdge("start_to_end", "start", "ok", "end", Map.of())),
                        Map.of("maxNodes", 20),
                        Map.of("start", Map.of("x", 10))
                ), Map.of(), null, null, Instant.parse("2026-08-25T10:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateEntityConverterTest"), java.time.Instant.EPOCH));

        WorkflowTemplateEntity entity = converter.toEntity(template);
        WorkflowTemplate restored = converter.toDomain(entity);

        assertThat(entity.getFlowMode()).isEqualTo("GRAPH");
        assertThat(entity.getGraphPayload()).contains("start_to_end");
        assertThat(restored.graphDefinition().edges()).hasSize(1);
        assertThat(restored.graphDefinition().edges().getFirst().edgeKey()).isEqualTo("start_to_end");
        assertThat(restored.graphDefinition().limits()).containsEntry("maxNodes", 20);
    }


    @Test
    void corruptStoredMaintenanceIdentityIsRejectedWithoutHistoricalFallback() {
        var converter = new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        for (String type : List.of("CUSTOMER", "ANONYMOUS", "UNKNOWN_HISTORY")) {
            var row = currentEntity("{}");
            row.setUpdatedByType(type);
            row.setUpdatedById(71L);
            row.setUpdatedExecutionReference(null);
            assertThatThrownBy(() -> converter.toDomain(row)).isExactlyInstanceOf(StoredTemplateDataException.class);
        }
        for (Long id : java.util.Arrays.asList(null, 0L, -1L)) {
            var row = currentEntity("{}"); row.setUpdatedByType("SYS_USER"); row.setUpdatedById(id); row.setUpdatedExecutionReference(null);
            assertThatThrownBy(() -> converter.toDomain(row)).isExactlyInstanceOf(StoredTemplateDataException.class);
        }
        var mixed = currentEntity("{}"); mixed.setUpdatedByType("SYS_USER"); mixed.setUpdatedById(71L); mixed.setUpdatedExecutionReference("job:72");
        assertThatThrownBy(() -> converter.toDomain(mixed)).isExactlyInstanceOf(StoredTemplateDataException.class);
        var unknownSystem = currentEntity("{}"); unknownSystem.setUpdatedExecutionReference(null);
        assertThatThrownBy(() -> converter.toDomain(unknownSystem)).isExactlyInstanceOf(StoredTemplateDataException.class);
    }

    private WorkflowNodeTemplate node(String nodeKey, int sortNo) {
        return new WorkflowNodeTemplate(nodeKey, "Node " + nodeKey, io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "workflow.node", sortNo, true, Map.of(), Map.of(), Map.of(), Map.of());
    }

    private static WorkflowTemplateEntity currentEntity(String standaloneDesigner) {
        WorkflowTemplateEntity entity = new WorkflowTemplateEntity();
        entity.setCreatedByType("SYSTEM");
        entity.setCreatedById(null);
        entity.setCreatedExecutionReference("fixture:WorkflowTemplateEntityConverterTest");
        entity.setCreatedAt(java.time.Instant.EPOCH);
        entity.setUpdatedByType("SYSTEM");
        entity.setUpdatedById(null);
        entity.setUpdatedExecutionReference("fixture:WorkflowTemplateEntityConverterTest");
        entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setDesignerPayload("{}");
        entity.setConfigPayload("{}");
        entity.setCompiledPayload("{}");
        entity.setGraphPayload("{\"edges\":[],\"limits\":{}}");
        entity.setNodesPayload("[]");
        entity.setFlowMode("GRAPH");
        entity.setId(9101L);
        entity.setAppId(11L);
        entity.setTenantId(101L);
        entity.setFlowCode("legacy_designer");
        entity.setFlowName("Legacy designer");
        entity.setFlowMode("GRAPH");
        entity.setVersion(1);
        entity.setStatus(WorkflowTemplateStatus.PUBLISHED.name());
        entity.setNodesPayload("[]");
        entity.setGraphPayload("""
                {"edges":[],"limits":{}}
                """);
        entity.setDesignerPayload(standaloneDesigner == null ? "{}" : standaloneDesigner);
        return entity;
    }

    private void assertJsonStructureEquals(String expected, String actual) throws Exception {
        assertThat(objectMapper.readTree(actual)).isEqualTo(objectMapper.readTree(expected));
    }

    private static void assertPreciseNullableMap(Map<String, Object> value) {
        assertThat(value).containsKey("nullable");
        assertThat(value.get("nullable")).isNull();
        assertThat(value.get("precise"))
                .isInstanceOf(BigDecimal.class)
                .isEqualTo(new BigDecimal("1234567890.123456789012345678901234567890"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> objectList(Object value) {
        return (List<Object>) value;
    }
}
