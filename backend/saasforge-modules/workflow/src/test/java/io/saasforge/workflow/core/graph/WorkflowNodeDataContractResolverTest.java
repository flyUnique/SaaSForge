package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNodeDataContractResolverTest {

    @Test
    void returnsOnlySingleMatchAfterInvokingEveryProviderWithExactRequest() {
        WorkflowNodeDataContractRequest request = request(9L, 7L);
        WorkflowNodeDataContract expected = contract();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<WorkflowNodeDataContractRequest> seen = new AtomicReference<>();
        WorkflowNodeDataContractResolver resolver = new WorkflowNodeDataContractResolver(List.of(
                candidate -> {
                    calls.incrementAndGet();
                    seen.set(candidate);
                    return Optional.of(expected);
                },
                candidate -> {
                    calls.incrementAndGet();
                    return Optional.empty();
                }
        ));

        assertThat(resolver.require(request)).isSameAs(expected);
        assertThat(calls).hasValue(2);
        assertThat(seen.get()).isSameAs(request);
    }

    @Test
    void failsClosedForZeroOrDuplicateProvidersIndependentlyOfProviderOrder() {
        WorkflowNodeDataContract shared = contract();
        assertUnavailable(new WorkflowNodeDataContractResolver(List.of(request -> Optional.empty())));
        assertUnavailable(new WorkflowNodeDataContractResolver(List.of(
                request -> Optional.of(shared),
                request -> Optional.of(shared)
        )));
    }

    @Test
    void invokesLaterProvidersAfterNullOptionalOrExceptionWithoutLeakingCause() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowNodeDataContractResolver resolver = new WorkflowNodeDataContractResolver(List.of(
                request -> {
                    calls.incrementAndGet();
                    return null;
                },
                request -> {
                    calls.incrementAndGet();
                    throw new IllegalStateException("secret");
                },
                request -> {
                    calls.incrementAndGet();
                    return Optional.of(contract());
                }
        ));

        assertThatThrownBy(() -> resolver.require(request(5L, 4L)))
                .isInstanceOf(WorkflowDataSchemaUnavailableException.class)
                .hasMessage("Workflow data schema is unavailable")
                .hasNoCause()
                .hasNoSuppressedExceptions()
                .satisfies(error -> assertThat(error.toString()).doesNotContain("secret"));
        assertThat(calls).hasValue(3);
    }

    @Test
    void rejectsInvalidRequestScopeWithoutDefaultingAppOrTenant() {
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(null, null, "flow", 1, node("source")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(1L, 0L, "flow", 1, node("source")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowNodeDataContractRequest(1L, null, " ", 1, node("source")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void snapshotsProviderCollectionAndDoesNotCrossReadDistinctAppTenantRequests() {
        List<WorkflowNodeDataContractProvider> providers = new java.util.ArrayList<>();
        WorkflowNodeDataContract first = contract();
        WorkflowNodeDataContract second = new WorkflowNodeDataContract(
                new WorkflowDataSchema("second", "v1", WorkflowDataClassification.NORMAL, true, List.of()),
                Map.of()
        );
        providers.add(request -> request.appId() == 1L && request.tenantId() == 11L
                ? Optional.of(first)
                : request.appId() == 2L && request.tenantId() == 22L ? Optional.of(second) : Optional.empty());
        WorkflowNodeDataContractResolver resolver = new WorkflowNodeDataContractResolver(providers);
        providers.clear();

        assertThat(resolver.require(request(1L, 11L))).isSameAs(first);
        assertThat(resolver.require(request(2L, 22L))).isSameAs(second);
        assertThatThrownBy(() -> resolver.require(request(1L, 22L)))
                .isInstanceOf(WorkflowDataSchemaUnavailableException.class);
    }

    @Test
    void rejectsNullProviderMembersAndHasNoProviderPrecedence() {
        List<WorkflowNodeDataContractProvider> withNull = new java.util.ArrayList<>();
        withNull.add(request -> Optional.empty());
        withNull.add(null);
        assertThatThrownBy(() -> new WorkflowNodeDataContractResolver(withNull))
                .isInstanceOf(NullPointerException.class);
        WorkflowNodeDataContract shared = contract();
        assertUnavailable(new WorkflowNodeDataContractResolver(List.of(
                request -> Optional.of(shared), request -> Optional.of(shared)
        )));
        List<WorkflowNodeDataContractProvider> reversed = new java.util.ArrayList<>();
        reversed.add(request -> Optional.of(shared));
        reversed.add(request -> Optional.of(shared));
        java.util.Collections.reverse(reversed);
        assertUnavailable(new WorkflowNodeDataContractResolver(reversed));
    }

    @Test
    void visitsHeterogeneousProvidersInEitherOrderAndKeepsOneMatchSuccess() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowNodeDataContract match = contract();
        List<WorkflowNodeDataContractProvider> failing = new java.util.ArrayList<>();
        failing.add(request -> { calls.incrementAndGet(); return Optional.of(match); });
        failing.add(request -> { calls.incrementAndGet(); return Optional.empty(); });
        failing.add(request -> { calls.incrementAndGet(); throw new IllegalStateException("provider-secret"); });
        assertUnavailable(new WorkflowNodeDataContractResolver(failing));
        assertThat(calls).hasValue(3);
        calls.set(0);
        java.util.Collections.reverse(failing);
        assertUnavailable(new WorkflowNodeDataContractResolver(failing));
        assertThat(calls).hasValue(3);

        calls.set(0);
        List<WorkflowNodeDataContractProvider> success = new java.util.ArrayList<>();
        success.add(request -> { calls.incrementAndGet(); return Optional.of(match); });
        success.add(request -> { calls.incrementAndGet(); return Optional.empty(); });
        success.add(request -> { calls.incrementAndGet(); return Optional.empty(); });
        assertThat(new WorkflowNodeDataContractResolver(success).require(request(3L, 3L))).isSameAs(match);
        assertThat(calls).hasValue(3);
        calls.set(0);
        java.util.Collections.reverse(success);
        assertThat(new WorkflowNodeDataContractResolver(success).require(request(3L, 3L))).isSameAs(match);
        assertThat(calls).hasValue(3);
    }

    static WorkflowNodeDataContractRequest request(Long appId, Long tenantId) {
        return new WorkflowNodeDataContractRequest(appId, tenantId, "flow", 1, node("source"));
    }

    private static void assertUnavailable(WorkflowNodeDataContractResolver resolver) {
        assertThatThrownBy(() -> resolver.require(request(2L, null)))
                .isInstanceOf(WorkflowDataSchemaUnavailableException.class)
                .hasMessage("Workflow data schema is unavailable")
                .extracting(error -> ((WorkflowDataSchemaUnavailableException) error).code())
                .isEqualTo("WORKFLOW_DATA_SCHEMA_UNAVAILABLE");
    }

    static WorkflowNodeTemplate node(String key) {
        return new WorkflowNodeTemplate(
                key, key, WorkflowNodeType.TOOL, WorkflowOwnerType.PLATFORM, key, 1, false,
                Map.of(), Map.of(), Map.of(), Map.of()
        );
    }

    static WorkflowNodeDataContract contract() {
        WorkflowDataSchema schema = new WorkflowDataSchema(
                "schema", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(new WorkflowDataField(
                        "value", WorkflowDataType.STRING, null, true, false,
                        WorkflowDataClassification.NORMAL, true, true
                ))
        );
        return new WorkflowNodeDataContract(schema, Map.of("ok", schema));
    }
}
