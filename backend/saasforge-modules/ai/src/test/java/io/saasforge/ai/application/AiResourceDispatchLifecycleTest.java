package io.saasforge.ai.application;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationSearchCriteria;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AiResourceDispatchLifecycleTest {
    @Test void waitCreatesNoAttemptAndSuccessfulReplayNeedsNeitherNewRouteNorNewQuota() {
        var json = new JsonMapper();
        var rows = new Rows();
        var lifecycle = new AiInvocationLifecycleService(rows, new JsonAiInvocationPayloadCodec(json),
                new AiInvocationRetentionPolicy(Duration.ofDays(30)),
                Clock.fixed(Instant.parse("2026-10-27T00:00:00Z"), ZoneOffset.UTC),
                mock(io.saasforge.ai.port.AiInvocationDebugRepository.class), null);
        var calls = new AtomicInteger();
        AiModelProvider provider = new AiModelProvider() {
            public String providerCode() { return "actual-provider"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.MULTI_MESSAGE,AiProviderCapability.STRUCTURED_OUTPUT); }
            public AiModelResponse generate(AiModelRequest request) {
                calls.incrementAndGet();
                return new AiModelResponse("one", json.readTree("{\"outcome\":\"FINAL\",\"assistant\":{\"answer\":\"ok\"}}"), 1, 1);
            }
        };
        var codec = new AiPlannerEnvelopeCodec(json, (value, schema) -> { });
        var service = new GovernedModelTurnService((app, code) -> new AiResolvedModelProfile(
                new AiModelProfile("profile", "actual-provider", "model", 1000, 500), provider, provider.capabilities()),
                lifecycle, codec, json, Duration.ofSeconds(30));
        var command = command("hello");
        var wait = new IllegalStateException("RESOURCE_WAIT");
        AiResourceDispatch denied = (resolved, timeout, call) -> { throw wait; };
        assertThatThrownBy(() -> service.executeWithResources(command, denied)).isSameAs(wait);
        assertThat(rows.values).isEmpty();
        assertThat(calls).hasValue(0);
        var success = service.executeWithResources(command, (resolved, timeout, call) -> {
            assertThat(resolved.provider().providerCode()).isEqualTo("actual-provider"); return call.get();
        });
        assertThat(success.status()).isEqualTo(GovernedModelTurnResult.Status.FINAL);
        assertThat(rows.values.values()).singleElement().satisfies(row -> assertThat(row.attemptCount()).isOne());
        var replayOnly = new GovernedModelTurnService((app, code) -> { throw new AssertionError("must not resolve a new route"); },
                lifecycle, codec, json, Duration.ofSeconds(30));
        assertThat(replayOnly.executeWithResources(command, denied).idempotent()).isTrue();
        assertThat(calls).hasValue(1);
        var saved = rows.values.values().iterator().next();
        var now = Instant.parse("2026-10-27T00:00:00Z");
        rows.values.put(saved.id(), saved.running(1, now.plusSeconds(60), now));
        assertThat(replayOnly.executeWithResources(command, denied).status()).isEqualTo(GovernedModelTurnResult.Status.IN_PROGRESS);
        rows.values.put(saved.id(), saved.failed("AI_STREAM_OUTCOME_UNKNOWN", "{}", now));
        assertThat(replayOnly.executeWithResources(command, denied).safeErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(rows.values.values()).singleElement().satisfies(row -> assertThat(row.attemptCount()).isOne());
        assertThat(calls).hasValue(1);
        rows.values.put(saved.id(), saved);
        assertThatThrownBy(() -> replayOnly.executeWithResources(command("changed"), denied))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("AI_IDEMPOTENCY_CONFLICT");
    }
    private static ExecuteGovernedModelTurnCommand command(String text) {
        var context = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),
                new AppContext(10L,"app","App",0L),new SecurityActor(PrincipalType.SYS_USER,88L,"User","INTERNAL"),
                Set.of(),Set.of(),List.of(),"trace");
        return new ExecuteGovernedModelTurnCommand(context,"profile",List.of(AiMessage.userText(text)),
                new JsonMapper().readTree("{\"type\":\"object\"}"),List.of(),AiToolChoiceMode.NONE,0.2,100,"GENERIC","request","same-call");
    }
    static final class Rows implements AiInvocationRepository {
        final Map<Long,AiInvocation> values = new LinkedHashMap<>();
        public void insert(AiInvocation value) { values.put(value.id(),value); }
        public Optional<AiInvocation> findById(Long app,Long tenant,Long id) { return Optional.ofNullable(values.get(id)).filter(v -> v.sourceAppId().equals(app)&&v.tenantId().equals(tenant)); }
        public Optional<AiInvocation> findByIdForUpdate(Long app,Long tenant,Long id) { return findById(app,tenant,id); }
        public Optional<AiInvocation> findByIdempotencyKey(Long app,Long tenant,AiInvocationType type,String useCase,String bizType,String bizId,String key) {
            return values.values().stream().filter(v -> v.sourceAppId().equals(app)&&v.tenantId().equals(tenant)&&v.invocationType()==type
                    &&v.bizType().equals(bizType)&&v.bizId().equals(bizId)&&v.idempotencyKey().equals(key)).findFirst();
        }
        public boolean updateIfVersionMatches(AiInvocation value,long version) {
            if (values.get(value.id()).versionNo()!=version) return false; values.put(value.id(),value); return true;
        }
        public Optional<AiInvocation> findByAsyncJobId(Long app,Long tenant,Long job) { return Optional.empty(); }
        public List<AiInvocation> findByBusinessReference(Long a,Long t,AiInvocationType type,String bt,String bi,List<AiInvocationStatus> s,int limit) { return List.of(); }
        public List<AiInvocation> findByUseCaseAndBizIdPrefix(Long a,Long t,AiInvocationType type,String u,String bt,String bi,List<AiInvocationStatus> s,int limit) { return List.of(); }
        public List<AiInvocation> findPage(Long a,Long t,int o,int l) { return List.of(); }
        public long countByScope(Long a,Long t) { return 0; }
        public List<AiInvocation> findPage(Long a,Long t,AiInvocationSearchCriteria c,int o,int l) { return List.of(); }
        public long countByScope(Long a,Long t,AiInvocationSearchCriteria c) { return 0; }
    }
}
