package io.saasforge.ai.application;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiMediaInputBinding;
import io.saasforge.ai.port.AiMediaInputVerifier;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

class AiVerifiedMediaDispatchTest {
    private static final Instant NOW = Instant.parse("2026-10-27T00:00:00Z");
    @Test void changingSignedTransportAfterWaitAndSuccessKeepsIdentityAndRejectsSemanticChanges() {
        var json = new JsonMapper();
        var rows = new AiResourceDispatchLifecycleTest.Rows();
        var lifecycle = new AiInvocationLifecycleService(rows,new JsonAiInvocationPayloadCodec(json),
                new AiInvocationRetentionPolicy(Duration.ofDays(30)), Clock.fixed(NOW,ZoneOffset.UTC), mock(AiInvocationDebugRepository.class),null);
        var calls = new AtomicInteger();
        AiModelProvider provider = new AiModelProvider() {
            public String providerCode() { return "actual"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.MULTI_MESSAGE,AiProviderCapability.STRUCTURED_OUTPUT); }
            public AiModelResponse generate(AiModelRequest request) {
                calls.incrementAndGet();
                assertThat(request.messages().getFirst().contentParts().get(1).url()).isEqualTo(URI.create("https://files.test/a?sign=second"));
                return new AiModelResponse("one",json.readTree("{\"answer\":\"ok\"}"),1,1);
            }
        };
        var codec = new AiPlannerEnvelopeCodec(json,(v,s) -> { });
        var service = new GovernedModelTurnService((app,code) -> new AiResolvedModelProfile(new AiModelProfile("profile","actual","model",1000,500),provider,provider.capabilities()),lifecycle,codec,json,Duration.ofSeconds(10));
        AiMediaInputVerifier verifier = (context,reference,url) -> new AiVerifiedMediaIdentity(context.appId(),context.tenantId(),reference,"a".repeat(64),"image/png",100,100);
        var bindings = List.of(new AiMediaInputBinding(0,1,99L));
        AiResourceDispatch denied = (profile,timeout,call) -> { throw new IllegalStateException("RESOURCE_WAIT"); };
        assertThatThrownBy(() -> service.executeWithVerifiedMedia(command("first","hello"),bindings,verifier,denied)).hasMessage("RESOURCE_WAIT");
        assertThat(rows.values).isEmpty();
        var success = service.executeWithVerifiedMedia(command("second","hello"),bindings,verifier,(p,t,c) -> c.get());
        assertThat(success.status()).isEqualTo(GovernedModelTurnResult.Status.FINAL);
        var replay = new GovernedModelTurnService((app,code) -> { throw new AssertionError("new route on replay"); },lifecycle,codec,json,Duration.ofSeconds(10));
        assertThat(replay.executeWithVerifiedMedia(command("third","hello"),bindings,verifier,denied).idempotent()).isTrue();
        assertThat(calls).hasValue(1);
        assertThat(rows.values.values()).singleElement().satisfies(v -> assertThat(v.requestPayload().payload()).doesNotContain("sign=").contains("urn:ai-media:"));
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(command("fourth","changed"),bindings,verifier,denied)).hasMessage("AI_IDEMPOTENCY_CONFLICT");
        AiMediaInputVerifier changed = (context,reference,url) -> new AiVerifiedMediaIdentity(context.appId(),context.tenantId(),reference,"b".repeat(64),"image/png",100,100);
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(command("fourth","hello"),bindings,changed,denied)).hasMessage("AI_IDEMPOTENCY_CONFLICT");
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(command("fourth","hello"),List.of(),verifier,denied)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(command("fourth","hello"),List.of(new AiMediaInputBinding(0,0,99L)),verifier,denied)).isInstanceOf(IllegalArgumentException.class);
        AiMediaInputVerifier foreign = (context,reference,url) -> new AiVerifiedMediaIdentity(88L,context.tenantId(),reference,"a".repeat(64),"image/png",100,100);
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(command("fourth","hello"),bindings,foreign,denied)).isInstanceOf(IllegalArgumentException.class);
        var saved = rows.values.values().iterator().next();
        rows.values.put(saved.id(),saved.failed("AI_STREAM_OUTCOME_UNKNOWN","{}",NOW));
        assertThat(replay.executeWithVerifiedMedia(command("fifth","hello"),bindings,verifier,denied).safeErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(calls).hasValue(1);
        rows.values.put(saved.id(),saved.running(1,NOW.minusSeconds(1),NOW.minusSeconds(2)));
        assertThat(replay.executeWithVerifiedMedia(command("sixth","hello"),bindings,verifier,denied).safeErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(rows.values.get(saved.id()).attemptCount()).isOne();
        var changedSchema=command("seventh","hello");
        changedSchema=new ExecuteGovernedModelTurnCommand(changedSchema.context(),changedSchema.modelProfileCode(),changedSchema.messages(),
                json.readTree("{\"type\":\"array\"}"),changedSchema.tools(),changedSchema.toolChoiceMode(),changedSchema.temperature(),changedSchema.maxOutputTokens(),changedSchema.bizType(),changedSchema.bizId(),changedSchema.idempotencyKey());
        var schemaCommand=changedSchema;
        assertThatThrownBy(() -> replay.executeWithVerifiedMedia(schemaCommand,bindings,verifier,denied)).hasMessage("AI_IDEMPOTENCY_CONFLICT");
    }
    @Test
    void ownedResponseWithoutRetainedBodyExpiresToUnknownWithoutAnotherProviderRequest() {
        var json = new JsonMapper();
        var rows = spy(new AiResourceDispatchLifecycleTest.Rows());
        var debug = mock(AiInvocationDebugRepository.class);
        var failure = new org.springframework.dao.TransientDataAccessResourceException("controlled result write failure");
        doThrow(failure).when(rows).updateIfVersionMatches(argThat(row -> row.status() == AiInvocationStatus.SUCCEEDED), anyLong());
        var payloadCodec = new JsonAiInvocationPayloadCodec(json);
        var retention = new AiInvocationRetentionPolicy(Duration.ofDays(30));
        var lifecycle = new AiInvocationLifecycleService(rows, payloadCodec, retention, Clock.fixed(NOW, ZoneOffset.UTC), debug, null);
        var calls = new AtomicInteger();
        var provider = new AiModelProvider() {
            @Override public String providerCode() { return "actual"; }
            @Override public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT); }
            @Override public AiModelResponse generate(AiModelRequest request) {
                calls.incrementAndGet();
                return new AiModelResponse("fixture-response", json.readTree("{\"answer\":\"ok\"}"), 1, 1);
            }
        };
        var codec = new AiPlannerEnvelopeCodec(json, (value, schema) -> { });
        var timeout = Duration.ofSeconds(10);
        var service = new GovernedModelTurnService((app, code) -> new AiResolvedModelProfile(
                new AiModelProfile("profile", "actual", "model", 1000, 500), provider, provider.capabilities()),
                lifecycle, codec, json, timeout);
        var base = command("initial", "hello");
        var owner = json.createObjectNode().put("groupId", "501");
        var command = new ExecuteGovernedModelTurnCommand(base.context(), base.modelProfileCode(), base.messages(), base.responseJsonSchema(),
                base.tools(), base.toolChoiceMode(), base.temperature(), base.maxOutputTokens(), "FILE_PARSE_REQUEST", "301", "formal:501", timeout, owner);
        var bindings = List.of(new AiMediaInputBinding(0, 1, 99L));
        AiMediaInputVerifier verifier = (context, reference, url) -> new AiVerifiedMediaIdentity(
                context.appId(), context.tenantId(), reference, "a".repeat(64), "image/png", 100, 100);

        assertThatThrownBy(() -> service.executeOwnedWithVerifiedMedia(command, bindings, verifier,
                (profile, duration, call) -> call.get(), (id, attempt, streaming) -> true)).isSameAs(failure);
        var original = rows.values.values().iterator().next();
        assertThat(original.status()).isEqualTo(AiInvocationStatus.RUNNING);
        assertThat(original.hasRetainedResult()).isFalse();
        assertThat(service.recoverOwnedFinal(command.context(), command.bizType(), command.bizId(), command.idempotencyKey(), owner))
                .hasValueSatisfying(result -> assertThat(result.status()).isEqualTo(GovernedModelTurnResult.Status.IN_PROGRESS));

        var expiredAt = NOW.plusSeconds(41);
        var expired = new AiInvocationLifecycleService(rows, payloadCodec, retention, Clock.fixed(expiredAt, ZoneOffset.UTC), debug, null);
        var recovery = new GovernedModelTurnService((app, code) -> { throw new AssertionError("Route lookup on recovery"); },
                expired, codec, json, timeout);
        var result = recovery.executeOwnedWithVerifiedMedia(command, bindings, verifier,
                (profile, duration, call) -> { throw new AssertionError("Resource claim on recovery"); },
                (id, attempt, streaming) -> { throw new AssertionError("Provider admission on recovery"); });

        assertThat(result.invocationId()).isEqualTo(original.id());
        assertThat(result.safeErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(result.retryable()).isFalse();
        assertThat(rows.values.values()).singleElement().satisfies(row -> {
            assertThat(row.attemptCount()).isOne();
            assertThat(row.status()).isEqualTo(AiInvocationStatus.FAILED);
            assertThat(row.hasRetainedResult()).isFalse();
            verify(debug).finishAttempt(row.sourceAppId(), row.tenantId(), row.id(), 1, AiInvocationAttemptStatus.OUTCOME_UNKNOWN,
                    null, row.providerErrorCode(), row.resultSummaryPayload(), expiredAt);
        });
        assertThat(calls).hasValue(1);
    }

    static ExecuteGovernedModelTurnCommand command(String signature,String text) {
        var context = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,88L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        return new ExecuteGovernedModelTurnCommand(context,"profile",List.of(new AiMessage(AiMessageRole.USER,List.of(AiContentPart.text(text),AiContentPart.imageUrl(URI.create("https://files.test/a?sign="+signature))))),
                new JsonMapper().readTree("{\"type\":\"object\"}"),List.of(),AiToolChoiceMode.NONE,0.2,100,"GENERIC","request","same-media-call");
    }
}
