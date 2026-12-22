package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.CODEC;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.HASHER;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.OTHER_HASH;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.compiled;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.nativeTemplate;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.instance;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.identity;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.payload;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.map;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.list;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.raw;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class WorkflowPublishedReleaseLoaderTest {
    private final WorkflowTemplateRepository templates = mock(WorkflowTemplateRepository.class);
    private final WorkflowPublishedReleaseLoader loader = new WorkflowPublishedReleaseLoader(templates, CODEC, HASHER);

    @Test
    void startRejectsAnUncompiledPublishedGraphBeforeRuntimeActivation() {
        releaseInvalid(() -> loader.loadSelectedForStart(nativeTemplate(1), 11L, 101L, "flow"));
        verifyNoInteractions(templates);
    }

    @Test
    void persistedGraphMustHaveAnExactTemplateAndContentBinding() {
        assertThatThrownBy(() -> instance(null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> instance(9001L, null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(templates);
    }

    @Test
    void selectedReleaseLoadsOnlyItsAuthenticatedPlan() {
        var template = compiled(nativeTemplate(1), true);
        var release = loader.loadSelectedForStart(template, 11L, 101L, "flow");
        assertThat(release.template()).isSameAs(template);
        assertThat(release.snapshot()).isNotNull();
        assertThat(release.contentHash()).isEqualTo(template.contentHash());
        assertThat(release.graph().startNodeKey()).isEqualTo("start");
        verifyNoInteractions(templates);
    }

    @Test
    void exactMissNeverUsesVisibilityOrCurrentVersionFallback() {
        notFound(() -> loader.loadForInstance(instance(9001L, OTHER_HASH)));
        verify(templates).findByIdForRuntime(11L, 101L, 9001L);
        verifyNoMoreInteractions(templates);
    }

    @Test
    void expectedHashCannotSelectAnotherPublishedContent() {
        var template = compiled(nativeTemplate(1), true);
        when(templates.findByIdForRuntime(11L, 101L, 9001L)).thenReturn(Optional.of(template));
        releaseInvalid(() -> loader.loadForInstance(instance(9001L, OTHER_HASH)));
        assertThat(loader.loadForInstance(instance(9001L, template.contentHash())).template()).isSameAs(template);
    }

    @Test
    void wrongAppTenantTemplateStatusOrVersionCannotAcquireBinding() {
        var original = compiled(nativeTemplate(1), true);
        for (WorkflowTemplate invalid : List.of(
                identity(original, 9001L, 12L, null, "flow", 3, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED),
                identity(original, 9001L, 11L, 102L, "flow", 3, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED),
                identity(original, 9002L, 11L, null, "flow", 3, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED),
                identity(original, 9001L, 11L, null, "flow", 4, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED),
                identity(original, 9001L, 11L, null, "flow", 3, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.DRAFT))) {
            when(templates.findByIdForRuntime(11L, 101L, 9001L)).thenReturn(Optional.of(invalid));
            bindingInvalid(() -> loader.loadForInstance(instance(9001L, original.contentHash())));
        }
    }

    @Test
    void twoAppsAndRuntimeTenantsKeepTheBoundOwnerAfterSameVersionOverrides() {
        var repository = new InMemoryWorkflowTemplateRepository();
        var scoped = new WorkflowPublishedReleaseLoader(repository, CODEC, HASHER);
        for (long app : new long[]{11L, 12L}) {
            long sharedId = app * 1000;
            var author = identity(nativeTemplate(1), sharedId, app, null, "flow", 3,
                    WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED);
            var shared = compiled(author, true);
            repository.insert(shared);
            for (long tenant : new long[]{101L, 102L}) {
                var bound = instance(app, tenant, 7001L, "flow", 3, WorkflowFlowMode.GRAPH, sharedId, shared.contentHash());
                var override = compiled(identity(author, sharedId + tenant, app, tenant, "flow", 3,
                        WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED), true);
                repository.insert(override);
                assertThat(scoped.loadForInstance(bound).template().id()).isEqualTo(sharedId);
                assertThat(scoped.loadForInstance(instance(app, tenant, 7001L, "flow", 3,
                        WorkflowFlowMode.GRAPH, override.id(), override.contentHash())).template().tenantId()).isEqualTo(tenant);
                notFound(() -> scoped.loadForInstance(instance(app == 11L ? 12L : 11L, tenant, 7001L,
                        "flow", 3, WorkflowFlowMode.GRAPH, sharedId, shared.contentHash())));
                notFound(() -> scoped.loadForInstance(instance(app, tenant == 101L ? 102L : 101L, 7001L,
                        "flow", 3, WorkflowFlowMode.GRAPH, override.id(), override.contentHash())));
            }
        }
    }

    @Test
    void archivedReleaseCanOnlyBeReadAfterTermination() {
        var published = compiled(nativeTemplate(1), true);
        var archived = identity(published, published.id(), 11L, null, "flow", 3,
                WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.ARCHIVED);
        when(templates.findByIdForRuntime(11L, 101L, 9001L)).thenReturn(Optional.of(archived));
        bindingInvalid(() -> loader.loadForInstance(instance(9001L, published.contentHash())));
        assertThat(loader.loadForInstanceForRead(instance(9001L, published.contentHash())).template()).isSameAs(archived);
    }

    @Test
    void storageCorruptionIsNormalizedAndInfrastructureFailureStillPropagates() {
        when(templates.findByIdForRuntime(11L, 101L, 9001L)).thenThrow(StoredTemplateDataException.invalid());
        releaseInvalid(() -> loader.loadForInstance(instance(9001L, OTHER_HASH)));
        var failure = new IllegalStateException("database unavailable");
        doThrow(failure).when(templates).findByIdForRuntime(11L, 101L, 9001L);
        assertThatThrownBy(() -> loader.loadForInstance(instance(9001L, OTHER_HASH))).isSameAs(failure);
    }

    @Test
    void unknownControlExecutionModesAreRejectedEvenWithCoherentHashes() {
        var template = nativeTemplate(1);
        var raw = mutableJson(raw(template, true));
        map(map(raw.get("conditions")).get("gate")).put("executionMode", "UNSUPPORTED");
        String digest = HASHER.authoringDigest(template);
        String hash = HASHER.releaseHash(digest, raw);
        raw.put("schemaVersion", 1);
        raw.put("release", Map.of("authoringDigest", digest, "contentHash", hash));
        releaseInvalid(() -> loader.loadSelectedForStart(payload(template, raw, hash), 11L, 101L, "flow"));
    }

    static Stream<Consumer<Map<String, Object>>> corruptExecutionFacts() {
        List<Consumer<Map<String, Object>>> mutations = new ArrayList<>();
        mutations.add(raw -> map(raw.get("graph")).put("graphDigest", OTHER_HASH));
        mutations.add(raw -> map(raw.get("release")).put("authoringDigest", OTHER_HASH));
        for (String key : List.of("normalizedExpressionDigest", "functionRegistryDigest", "contextSchemaDigest", "policyDigest")) {
            mutations.add(raw -> rule(raw).put(key, OTHER_HASH));
        }
        mutations.add(raw -> rule(raw).put("resultType", "STRING"));
        mutations.add(raw -> map(rule(raw).get("definition")).put("source", "HOSTILE source"));
        mutations.add(raw -> map(rule(raw).get("policySnapshot")).put("securityProfileVersion", "HOSTILE"));
        mutations.add(raw -> map(rule(raw).get("contextSchemaSnapshot")).put("schemaVersion", "HOSTILE"));
        mutations.add(raw -> map(raw.get("edgeInputMappings")).remove("a"));
        mutations.add(raw -> map(raw.get("edgeInputMappings")).put("extra", Map.of("mode", "PASSTHROUGH", "entries", List.of())));
        return mutations.stream();
    }

    @ParameterizedTest
    @MethodSource("corruptExecutionFacts")
    void innerIntegrityFailuresRemainSafeEvenWithRecomputedOuterHash(Consumer<Map<String, Object>> mutate) {
        var t = nativeTemplate(1);
        Map<String, Object> raw = mutableJson(raw(t, true));
        mutate.accept(raw);
        String digest = (String) map(raw.get("release")).get("authoringDigest");
        String contentHash = HASHER.releaseHash(digest, raw);
        raw.put("schemaVersion", 1);
        raw.put("release", Map.of("authoringDigest", digest, "contentHash", contentHash));
        releaseInvalid(() -> loader.loadSelectedForStart(payload(t, raw, contentHash), 11L, 101L, "flow"));
    }

    @Test
    void databaseHashMustMatchDecodedHashAndAuthorDigestMustMatchTemplate() {
        var t = compiled(nativeTemplate(1), true);
        releaseInvalid(() -> loader.loadSelectedForStart(payload(t, t.compiledPayload(), OTHER_HASH), 11L, 101L, "flow"));
        var envelope = new LinkedHashMap<>(t.compiledPayload());
        envelope.put("release", Map.of("authoringDigest", HASHER.authoringDigest(t), "contentHash", OTHER_HASH));
        releaseInvalid(() -> loader.loadSelectedForStart(payload(t, envelope, OTHER_HASH), 11L, 101L, "flow"));
    }

    private static Map<String, Object> rule(Map<String, Object> raw) {
        return list(map(map(raw.get("conditions")).get("gate")).get("rules")).getFirst();
    }

    private static Map<String, Object> mutableJson(Map<String, Object> input) {
        Map<String, Object> result = new LinkedHashMap<>();
        input.forEach((key, value) -> result.put(key, mutableValue(value)));
        return result;
    }

    private static Object mutableValue(Object value) {
        if (value instanceof Map<?, ?> object) { return mutableJson(map(object)); }
        if (value instanceof List<?> items) { return new ArrayList<>(items.stream().map(WorkflowPublishedReleaseLoaderTest::mutableValue).toList()); }
        return value;
    }

    private static String hash(String value, String equal) {
        return value == null ? null : value.equals("equal") ? equal : value.equals("different") ? OTHER_HASH : value;
    }

    static void releaseInvalid(Runnable action) { safeFailure(action, "WORKFLOW_TEMPLATE_RELEASE_INVALID", "Workflow template release is invalid"); }
    static void bindingInvalid(Runnable action) { safeFailure(action, "WORKFLOW_TEMPLATE_BINDING_INVALID", "Workflow template binding is invalid"); }
    static void notFound(Runnable action) { safeFailure(action, "WORKFLOW_TEMPLATE_NOT_FOUND", "Workflow template was not found"); }
    private static void safeFailure(Runnable action, String code, String message) {
        assertThatThrownBy(action::run).isExactlyInstanceOf(WorkflowRuntimeException.class).satisfies(failure -> {
            var safe = (WorkflowRuntimeException) failure;
            assertThat(safe.errorCode()).isEqualTo(code);
            assertThat(safe.getMessage()).isEqualTo(message);
            assertThat(safe.getCause()).isNull();
            assertThat(safe.getSuppressed()).isEmpty();
            assertThat(safe.getStackTrace()).isEmpty();
            assertThat(safe.details()).isEmpty();
        });
    }
}
