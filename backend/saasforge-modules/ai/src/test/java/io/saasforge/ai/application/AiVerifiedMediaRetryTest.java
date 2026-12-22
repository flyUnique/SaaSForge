package io.saasforge.ai.application;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiMediaInputBinding;
import io.saasforge.ai.port.AiMediaInputVerifier;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiVerifiedMediaRetryTest {
    @Test void retryableFailureRefreshesOnlyTransportAndReusesOriginalInvocationWithNextAttempt() {
        var json=new JsonMapper(); var rows=new AiResourceDispatchLifecycleTest.Rows(); var clock=new MutableClock();
        var lifecycle=new AiInvocationLifecycleService(rows,new JsonAiInvocationPayloadCodec(json),new AiInvocationRetentionPolicy(Duration.ofDays(30)),clock,mock(AiInvocationDebugRepository.class),null);
        List<String> urls=new ArrayList<>();
        AiModelProvider provider=new AiModelProvider() {
            public String providerCode() { return "actual"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.MULTI_MESSAGE,AiProviderCapability.STRUCTURED_OUTPUT); }
            public AiModelResponse generate(AiModelRequest request) {
                urls.add(request.messages().getFirst().contentParts().get(1).url().toString());
                if(urls.size()==1) throw new ProviderException("TEMPORARY","temporary",true);
                return new AiModelResponse("ok",json.readTree("{\"answer\":\"ok\"}"),1,1);
            }
        };
        var service=new GovernedModelTurnService((a,c) -> new AiResolvedModelProfile(new AiModelProfile("profile","actual","model",1000,500),provider,provider.capabilities()),
                lifecycle,new AiPlannerEnvelopeCodec(json,(v,s) -> { }),json,Duration.ofSeconds(10));
        AiMediaInputVerifier verifier=(ctx,id,url) -> new AiVerifiedMediaIdentity(ctx.appId(),ctx.tenantId(),id,"a".repeat(64),"image/png",100,100);
        var bindings=List.of(new AiMediaInputBinding(0,1,99L));
        var first=service.executeWithVerifiedMedia(AiVerifiedMediaDispatchTest.command("first","hello"),bindings,verifier,(p,t,c)->c.get());
        assertThat(first.retryable()).isTrue(); clock.now=first.retryAt().plusSeconds(1);
        var second=service.executeWithVerifiedMedia(AiVerifiedMediaDispatchTest.command("fresh","hello"),bindings,verifier,(p,t,c)->c.get());
        assertThat(second.status()).isEqualTo(GovernedModelTurnResult.Status.FINAL);
        assertThat(second.invocationId()).isEqualTo(first.invocationId());
        assertThat(rows.values.get(first.invocationId()).attemptCount()).isEqualTo(2);
        assertThat(urls).containsExactly("https://files.test/a?sign=first","https://files.test/a?sign=fresh");
    }
    private static class MutableClock extends Clock {
        Instant now=Instant.parse("2026-10-27T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
    }
}
