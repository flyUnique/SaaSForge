package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiInvocationAttempt;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationDebugSnapshot;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiInvocationQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-25T09:00:00Z");

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private AiInvocationRepository repository;
    @Mock
    private AiInvocationPayloadCodec payloadCodec;
    @Mock
    private AiInvocationDebugRepository debugRepository;

    private AiInvocationQueryService service;

    @BeforeEach
    void setUp() {
        service = new AiInvocationQueryService(repository, payloadCodec, objectMapper, clock, debugRepository);
    }

    @Test
    void readsDetailByTrustedSourceAppAndTenantWithoutExposingSensitivePayloadByDefault() {
        AiInvocation invocation = invocation(1L, 101L, 5001L);
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation));

        AiInvocationView view = service.get(context(1L, 101L, "ai:invocation:read"), 5001L, false);

        assertThat(view.invocationId()).isEqualTo(5001L);
        assertThat(view.result()).isNull();
        assertThat(objectMapper.valueToTree(view).path("request").isNull()).isTrue();
        verify(repository).findById(1L, 101L, 5001L);
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void readsScopedDebugSnapshotAndAttemptTimelineWithoutSensitivePayload() {
        AiInvocation invocation = invocation(1L, 101L, 5001L);
        AiInvocationDebugSnapshot snapshot = new AiInvocationDebugSnapshot(
                6001L, 1L, 101L, 5001L, "a".repeat(64), "{\"messageCount\":1}", NOW.minusSeconds(60)
        );
        AiInvocationAttempt attempt = new AiInvocationAttempt(
                6002L, 1L, 101L, 5001L, 1, AiInvocationAttemptStatus.SUCCEEDED,
                "provider-1", null, "{\"status\":\"SUCCEEDED\"}", NOW.minusSeconds(30), NOW, 30000L
        );
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation));
        when(debugRepository.findSnapshot(1L, 101L, 5001L)).thenReturn(Optional.of(snapshot));
        when(debugRepository.findAttempts(1L, 101L, 5001L)).thenReturn(List.of(attempt));
        service = new AiInvocationQueryService(repository, payloadCodec, objectMapper, clock, debugRepository);

        AiInvocationDebugView view = service.getDebug(context(1L, 101L, "ai:invocation:read"), 5001L);

        assertThat(view.contextSnapshotPayload()).isEqualTo("{\"messageCount\":1}");
        assertThat(view.attempts()).singleElement().satisfies(value -> {
            assertThat(value.status()).isEqualTo("SUCCEEDED");
            assertThat(value.durationMillis()).isEqualTo(30000L);
        });
        assertThat(view.invocation().result()).isNull();
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void decodesRetainedResponseOnlyForTheAuthorizedSourceAppAndTenant() throws Exception {
        AiInvocation invocation = invocation(2L, 202L, 5002L);
        JsonNode plaintext = objectMapper.readTree("""
                {"summary":"ok","confidence":0.98}
                """);
        when(repository.findById(2L, 202L, 5002L)).thenReturn(Optional.of(invocation));
        when(payloadCodec.decode(any(), eq(invocation.responsePayload()))).thenReturn(plaintext);
        when(payloadCodec.decode(any(), eq(invocation.requestPayload())))
                .thenReturn(objectMapper.readTree("{\"systemPrompt\":\"synthetic prompt\"}"));

        AiInvocationView view = service.get(
                context(2L, 202L, "ai:invocation:read", "ai:invocation:read-sensitive"),
                5002L,
                true
        );

        assertThat(view.result()).isEqualTo("{\"summary\":\"ok\",\"confidence\":0.98}");
        assertThat(objectMapper.valueToTree(view).path("request").asText())
                .isEqualTo("{\"systemPrompt\":\"synthetic prompt\"}");
        verify(payloadCodec).decode(new AiInvocationPayloadContext(2L, 202L, 5002L,
                AiInvocationType.STRUCTURED_USE_CASE, AiInvocationPayloadContext.Purpose.REQUEST), invocation.requestPayload());

        ArgumentCaptor<AiInvocationPayloadContext> payloadContextCaptor =
                ArgumentCaptor.forClass(AiInvocationPayloadContext.class);
        verify(payloadCodec).decode(payloadContextCaptor.capture(), eq(invocation.responsePayload()));
        assertThat(payloadContextCaptor.getValue().sourceAppId()).isEqualTo(2L);
        assertThat(payloadContextCaptor.getValue().tenantId()).isEqualTo(202L);
        assertThat(payloadContextCaptor.getValue().invocationId()).isEqualTo(5002L);
        assertThat(payloadContextCaptor.getValue().invocationType()).isEqualTo(AiInvocationType.STRUCTURED_USE_CASE);
        assertThat(payloadContextCaptor.getValue().purpose()).isEqualTo(AiInvocationPayloadContext.Purpose.RESPONSE);
    }

    @Test
    void listsInvocationsWithoutSensitiveCodec() {
        service = new AiInvocationQueryService(repository, null, objectMapper, clock, debugRepository);
        when(repository.findPage(1L, 101L, 0, 20)).thenReturn(List.of(invocation(1L, 101L, 5001L)));
        when(repository.countByScope(1L, 101L)).thenReturn(1L);

        AiInvocationPage page = service.list(new AiInvocationQuery(context(1L, 101L, "ai:invocation:read"), 1, 20));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().invocationId()).isEqualTo(5001L);
        assertThat(page.items().getFirst().result()).isNull();
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void readsDetailWithoutCodecWhenSensitiveResultIsNotRequested() {
        service = new AiInvocationQueryService(repository, null, objectMapper, clock, debugRepository);
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation(1L, 101L, 5001L)));

        AiInvocationView view = service.get(context(1L, 101L, "ai:invocation:read"), 5001L, false);

        assertThat(view.result()).isNull();
        assertThat(objectMapper.valueToTree(view).path("request").isNull()).isTrue();
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void refusesSensitiveReadsWhenCodecIsUnavailable() {
        service = new AiInvocationQueryService(repository, null, objectMapper, clock, debugRepository);
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation(1L, 101L, 5001L)));

        assertThatThrownBy(() -> service.get(
                context(1L, 101L, "ai:invocation:read", "ai:invocation:read-sensitive"),
                5001L,
                true
        ))
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("AI_FEATURE_UNAVAILABLE");

        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void refusesSensitiveReadsWhenContextDoesNotCarrySensitivePermission() {
        AiInvocation invocation = invocation(1L, 101L, 5003L);
        when(repository.findById(1L, 101L, 5003L)).thenReturn(Optional.of(invocation));

        assertThatThrownBy(() -> service.get(context(1L, 101L, "ai:invocation:read"), 5003L, true))
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("AI_INVOCATION_SENSITIVE_READ_FORBIDDEN");

        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void doesNotFallBackToNumericIdAcrossSourceAppsOrTenants() {
        when(repository.findById(2L, 202L, 5004L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(
                context(2L, 202L, "ai:invocation:read", "ai:invocation:read-sensitive"),
                5004L,
                true
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AI invocation not found");

        verify(repository).findById(2L, 202L, 5004L);
        verify(repository, never()).findById(1L, 101L, 5004L);
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void expiredPayloadsCannotBeReadBeforeCleanupRuns() {
        AiInvocation invocation = invocation(1L, 101L, 5001L);
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation));
        service = new AiInvocationQueryService(repository, payloadCodec, objectMapper,
                Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC), debugRepository);
        AiInvocationView view = service.get(context(1L, 101L, "ai:invocation:read-sensitive"), 5001L, true);
        assertThat(view.result()).isNull();
        assertThat(objectMapper.valueToTree(view).path("request").isNull()).isTrue();
        assertThat(objectMapper.valueToTree(view).path("requestStatus").asText()).isEqualTo("EXPIRED");
        verify(payloadCodec, never()).decode(any(), any());
    }

    @Test
    void clearedHistoricalRequestIsReportedWithoutDecodeion() {
        AiInvocation invocation = invocation(1L, 101L, 5001L, true);
        when(repository.findById(1L, 101L, 5001L)).thenReturn(Optional.of(invocation));
        AiInvocationView view = service.get(context(1L, 101L, "ai:invocation:read"), 5001L, false);
        assertThat(objectMapper.valueToTree(view).path("requestStatus").asText()).isEqualTo("REDACTED");
        verify(payloadCodec, never()).decode(any(), any());
    }

    private AiInvocation invocation(Long sourceAppId, Long tenantId, Long invocationId) {
        return invocation(sourceAppId, tenantId, invocationId, false);
    }

    private AiInvocation invocation(Long sourceAppId, Long tenantId, Long invocationId, boolean requestRedacted) {
        return new AiInvocation(invocationId, sourceAppId, tenantId, 7001L, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3, "oneapi", "qwen-plus", "idem-1", AiInvocationStatus.SUCCEEDED, 1, null, null, NOW.minusSeconds(30), requestRedacted ? new AiStoredPayload(null, storedPayload("request").fingerprint()) : storedPayload("request"), requestRedacted ? NOW : null, storedPayload("response"), null, "{\"summary\":\"safe\"}", "provider-1", null, NOW.plusSeconds(3600), NOW.minusSeconds(60), NOW.minusSeconds(10), NOW.minusSeconds(10), 0L, true);
    }

    private static AiStoredPayload storedPayload(String seed) {
        return new AiStoredPayload(seed + "-payload", new AiPayloadDigest("a".repeat(64))
        );
    }

    private static SecurityContext context(Long appId, Long tenantId, String... permissions) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "TCSP", "Tenant " + tenantId, 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                Set.of(permissions),
                List.of(),
                "trace-ai-query"
        );
    }
}
