package io.saasforge.app.workflow.designer;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.app.agent.workflow.AgentWorkflowToolCapabilityDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkflowDesignerToolTestServiceTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-09-08T01:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final AgentCapabilityRepository capabilities = mock(AgentCapabilityRepository.class);
    private final AgentCurrentSecurityContextResolver identities = mock(AgentCurrentSecurityContextResolver.class);
    private final AgentWorkflowToolCapabilityDispatcher dispatcher = mock(AgentWorkflowToolCapabilityDispatcher.class);
    private final LocalTrustedCapabilityHandler handler = mock(LocalTrustedCapabilityHandler.class);
    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();
    private final AtomicReference<AsyncJob> submitted = new AtomicReference<>();

    @Test
    void executesAnExplicitReadOnlySampleWithFrozenBindingAndCurrentIdentity() {
        var service = service();
        for (Long app : List.of(11L, 22L)) {
            var context = context(app).withSessionId(501L);
            var version = version(app);
            when(handler.supports(version)).thenReturn(true);
            when(handler.supportsReadOnlySample(version)).thenReturn(true);
            when(capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 101L)), version.ref())).thenReturn(Optional.of(version));
            when(identities.resolve(any())).thenReturn(context);
            org.mockito.Mockito.doAnswer(call -> {
                io.saasforge.agent.port.runtime.CapabilityDispatchCommand command = call.getArgument(0);
                io.saasforge.agent.port.runtime.ExpectedCapabilityBinding binding = call.getArgument(1);
                assertThat(command.context().appId()).isEqualTo(app);
                assertThat(binding.capabilityVersionId()).isEqualTo(version.id());
                assertThat(command.proposedArguments().path("limit").asInt()).isEqualTo(2);
                return CapabilityResults.executed(command.toolCallId(), mapper.createObjectNode().put("count", 2), AgentUsageDelta.empty());
            }).when(dispatcher).dispatch(any(), any());
            assertThat(service.supported(context, version)).isTrue();
            var response = service.submit(context, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of("limit", 2), "test-" + app);
            assertThat(response.status()).isEqualTo("QUEUED");
            assertThat(submitted.get().sourceAppId()).isEqualTo(app);
            assertThat(submitted.get().requestedBy().actorId()).isEqualTo(context.actor().actorId());
            var result = service.handle(submitted.get());
            assertThat(((Map<?, ?>) result.resultPayload().get("output")).get("output")).isEqualTo(Map.of("count", 2));
        }
    }

    @Test
    void rejectsUndeclaredExecutorsAndOtherAppsBeforeAnyDispatch() {
        var service = service();
        assertThat(service.supported(context(11L).withSessionId(501L), version(11L))).isFalse();
        when(jobs.findById(101L, 22L, 701L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(context(22L), 701L)).hasMessageContaining("not found");
        verify(dispatcher, never()).dispatch(any(), any());
    }

    @Test
    void rejectsARepositoryResultWithAnotherAppsPersistedScope() {
        var service = service();
        var context = context(11L).withSessionId(501L);
        var version = version(11L);
        when(handler.supports(version)).thenReturn(true);
        when(handler.supportsReadOnlySample(version)).thenReturn(true);
        service.submit(context, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of(), "one");
        when(jobs.findById(101L, 22L, 701L)).thenReturn(Optional.of(submitted.get()));
        assertThatThrownBy(() -> service.get(context(22L), 701L)).hasMessageContaining("not found");
    }

    @Test
    void permissionRevocationAndFrozenBindingChangesPreventQueuedExecution() {
        var service = service();
        var original = context(11L).withSessionId(501L);
        var version = version(11L);
        when(handler.supports(version)).thenReturn(true);
        when(handler.supportsReadOnlySample(version)).thenReturn(true);
        service.submit(original, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of(), "revoked");
        var revoked = new io.saasforge.security.SecurityContext(original.tenantContext(), original.appContext(),
                original.actor(), java.util.Set.of(), java.util.Set.of("agent:tool:read"), List.of(), "trace").withSessionId(501L);
        when(identities.resolve(any())).thenReturn(revoked);
        when(capabilities.findVisibleVersionByRef(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), any())).thenReturn(Optional.of(version));
        assertThat(service.handle(submitted.get()).resultPayload()).isEmpty();
        verify(dispatcher, never()).dispatch(any(), any());
        var narrowed = new io.saasforge.security.SecurityContext(original.tenantContext(), original.appContext(),
                original.actor(), java.util.Set.of(), original.permissionCodes(), List.of(), "trace").withSessionId(501L);
        when(identities.resolve(any())).thenReturn(narrowed);
        assertThat(service.handle(submitted.get()).resultPayload()).isEmpty();
        verify(dispatcher, never()).dispatch(any(), any());
        when(identities.resolve(any())).thenReturn(original);
        when(version.contentHash()).thenReturn("b".repeat(64));
        assertThat(service.handle(submitted.get()).resultPayload()).isEmpty();
        verify(dispatcher, never()).dispatch(any(), any());
    }

    @Test
    void rejectsReusedJobsWhosePersistedAppDoesNotMatchTheCaller() {
        var service = service();
        var version = version(11L);
        when(handler.supports(version)).thenReturn(true);
        when(handler.supportsReadOnlySample(version)).thenReturn(true);
        var security = context(11L).withSessionId(501L);
        service.submit(security, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of(), "same");
        var forged = mock(AsyncJob.class);
        when(forged.payload()).thenReturn(submitted.get().payload());
        when(forged.sourceAppId()).thenReturn(22L);
        var submitter = mock(AsyncJobService.class);
        when(submitter.submitOrGet(any(), any())).thenReturn(forged);
        beans.addBean("submit", submitter);
        assertThatThrownBy(() -> service.submit(security, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of(), "same"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope");
    }

    @Test
    void retriesWithAnotherTraceReuseTheSameJobAndKeepItsOriginalExecutionIdentity() {
        var service = service();
        var original = context(11L).withSessionId(501L);
        var retried = new io.saasforge.security.SecurityContext(original.tenantContext(), original.appContext(), original.tenantIds(),
                original.actor(), original.roleCodes(), original.permissionCodes(), original.dataScopes(), original.primaryOrgId(),
                original.orgIds(), original.positionIds(), "another-http-trace", original.authMethod()).withSessionId(501L);
        var version = version(11L);
        when(handler.supports(version)).thenReturn(true);
        when(handler.supportsReadOnlySample(version)).thenReturn(true);
        var first = service.submit(original, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of("limit", 2), "retry");
        when(jobs.findByIdempotencyKey(any(), any(), any(), any())).thenReturn(Optional.of(submitted.get()));
        var retry = service.submit(retried, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of("limit", 2), "retry");
        assertThat(retry.jobId()).isEqualTo(first.jobId());
        assertThat(retry.status()).isEqualTo("QUEUED");
        assertThat(((Map<?, ?>) submitted.get().payload().get("identity")).get("traceId")).isEqualTo(original.traceId());
        verify(jobs, org.mockito.Mockito.times(1)).insert(any());
    }

    @Test
    void theSameIdempotencyKeyStillRejectsDifferentArguments() {
        var service = service();
        var context = context(11L).withSessionId(501L);
        var version = version(11L);
        when(handler.supports(version)).thenReturn(true);
        when(handler.supportsReadOnlySample(version)).thenReturn(true);
        service.submit(context, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of("limit", 2), "retry");
        when(jobs.findByIdempotencyKey(any(), any(), any(), any())).thenReturn(Optional.of(submitted.get()));
        assertThatThrownBy(() -> service.submit(context, version, 801L, "sha256:" + "a".repeat(64), "tool", Map.of("limit", 3), "retry"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("different input");
        verify(jobs, org.mockito.Mockito.times(1)).insert(any());
    }

    private WorkflowDesignerToolTestService service() {
        when(dispatcher.supportsStandaloneReadOnlySamples()).thenReturn(true);
        when(jobs.findByIdempotencyKey(any(), any(), any(), any())).thenReturn(Optional.empty());
        doAnswer(call -> { submitted.set(call.getArgument(0)); return null; }).when(jobs).insert(any());
        beans.addBean("jobs", jobs);
        beans.addBean("submit", new AsyncJobService(
                jobs,
                () -> 701L,
                clock,
                new io.saasforge.asynctask.adapter.trigger.ThreadPoolAsyncJobTrigger(
                        mock(io.saasforge.asynctask.core.AsyncJobWorker.class), Runnable::run)
        ));
        beans.addBean("capabilities", capabilities);
        beans.addBean("identities", identities);
        beans.addBean("dispatcher", dispatcher);
        return new WorkflowDesignerToolTestService(beans.getBeanProvider(AsyncJobService.class), beans.getBeanProvider(AsyncJobRepository.class),
                beans.getBeanProvider(AgentCapabilityRepository.class), beans.getBeanProvider(AgentCurrentSecurityContextResolver.class),
                beans.getBeanProvider(AgentWorkflowToolCapabilityDispatcher.class), List.of(handler), mapper, clock);
    }

    private AgentCapabilityVersion version(Long app) {
        var version = mock(AgentCapabilityVersion.class);
        when(version.scope()).thenReturn(MetadataOwner.tenant(app, 101L));
        when(version.id()).thenReturn(app * 100);
        when(version.capabilityId()).thenReturn(app * 10);
        when(version.ref()).thenReturn(AgentCapabilityRef.of("read", 1));
        when(version.contentHash()).thenReturn("a".repeat(64));
        when(version.riskLevel()).thenReturn(AgentCapabilityRiskLevel.READ_ONLY);
        when(version.minimumApprovalMode()).thenReturn(AgentApprovalMode.NONE);
        when(version.executionTarget()).thenReturn(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        when(version.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
        return version;
    }
}
