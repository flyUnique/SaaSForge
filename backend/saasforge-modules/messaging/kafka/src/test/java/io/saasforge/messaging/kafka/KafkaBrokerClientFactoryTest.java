package io.saasforge.messaging.kafka;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.security.ExecutionScope;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.config.types.Password;
import org.apache.kafka.common.security.JaasContext;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaBrokerClientFactoryTest {
    @org.junit.jupiter.api.Test void publishesTypedCapabilitiesWithoutOpeningAnSdkClient() {
        var capability=new KafkaBrokerClientFactory().capabilities().orElseThrow();
        org.assertj.core.api.Assertions.assertThat(capability.authenticationModes()).containsExactlyInAnyOrder("NONE","PLAIN","SCRAM-SHA-256","SCRAM-SHA-512");
        org.assertj.core.api.Assertions.assertThat(capability.tlsSupported()).isEqualTo(true);
    }

    private final KafkaBrokerClientFactory factory = new KafkaBrokerClientFactory();

    @Test void isolatesEndpointsAndClientIdentityByConnectionAndRevision() {
        var first = factory.clientProperties(access(11L, 12L, "cluster-a:9092", "PLAINTEXT", "NONE", BrokerCredentials.none()), "producer");
        var second = factory.clientProperties(access(21L, 22L, "cluster-b:9092", "PLAINTEXT", "NONE", BrokerCredentials.none()), "producer");
        assertThat(first).containsEntry("bootstrap.servers", List.of("cluster-a:9092"));
        assertThat(second).containsEntry("bootstrap.servers", List.of("cluster-b:9092"));
        assertThat(first.get("client.id")).isNotEqualTo(second.get("client.id"));
        assertThat(first).doesNotContainKey("sasl.jaas.config");
    }

    @Test void plainAndScramUseOnlyFixedLoginModulesAndPreserveQuotedCredentials() {
        String secret = " secret\\\"\nend ";
        for (String auth : List.of("PLAIN", "SCRAM-SHA-256", "SCRAM-SHA-512")) {
            var values = factory.clientProperties(access(11L, 12L, "broker:9092", "SASL_SSL", auth,
                    new BrokerCredentials(MessagingCredentialKind.USERNAME_PASSWORD, "user\\\"", secret)), "producer");
            assertThat(values).containsEntry("sasl.mechanism", auth).containsEntry("ssl.endpoint.identification.algorithm", "https");
            assertThat(values.get("sasl.jaas.config")).isInstanceOf(Password.class);
            var entries = JaasContext.loadClientContext(values).configurationEntries();
            assertThat(entries).hasSize(1);
            assertThat(entries.getFirst().getOptions().get("username")).isEqualTo("user\\\"");
            assertThat(entries.getFirst().getOptions().get("password")).isEqualTo(secret);
            assertThat(entries.getFirst().getLoginModuleName()).isEqualTo(auth.equals("PLAIN")
                    ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                    : "org.apache.kafka.common.security.scram.ScramLoginModule");
        }
    }

    @Test void tlsUsesDefaultHostnameVerificationAndChecksGenerationForEachNewEngine() {
        var current = new java.util.concurrent.atomic.AtomicBoolean(true);
        var fixture = access(11L, 12L, "broker:9092", "SSL", "NONE", BrokerCredentials.none());
        var guarded = new ConnectionAccess(fixture.key(), fixture.settings(), fixture.lease(), () -> {
            if (!current.get()) throw new IllegalStateException("revoked");
        });
        var props = factory.clientProperties(guarded, "producer");
        assertThat(props).containsEntry("ssl.engine.factory.class", KafkaConnectionGenerationSslFactory.class);
        var ssl = new KafkaConnectionGenerationSslFactory();
        var parsed = new java.util.LinkedHashMap<String,Object>(new org.apache.kafka.clients.admin.AdminClientConfig(props).values());
        parsed.put(KafkaCredentialGenerationCallback.GENERATION_CHECK, guarded.checkGeneration());
        ssl.configure(parsed);
        try {
            assertThat(ssl.createClientSslEngine("broker", 9092, "https").getSSLParameters().getEndpointIdentificationAlgorithm())
                    .isEqualTo("https");
            current.set(false);
            assertThatThrownBy(() -> ssl.createClientSslEngine("broker", 9092, "https"))
                    .hasMessage("MESSAGING_KAFKA_GENERATION_UNAVAILABLE").hasNoCause();
        } finally {
            ssl.close();
        }
    }

    @Test void nativeProducerCloseFailureRemainsVisibleAndCanRetryTheSameInstance() {
        @SuppressWarnings("unchecked")
        var producer = (org.apache.kafka.clients.producer.Producer<String,String>)
                org.mockito.Mockito.mock(org.apache.kafka.clients.producer.Producer.class);
        var timeout = Duration.ofSeconds(2);
        org.mockito.Mockito.doThrow(new org.apache.kafka.common.KafkaException("native close failed"))
                .doNothing().when(producer).close(timeout);
        var handle = KafkaBrokerClientFactory.producerHandle(producer, timeout);
        assertThatThrownBy(handle::close).hasMessage("native close failed");
        handle.close();
        org.mockito.Mockito.verify(producer, org.mockito.Mockito.times(2)).close(timeout);
    }

    @Test void interruptionKeepsTheAdmittedNativeSendLeasedUntilItsTerminalCallback() throws Exception {
        var sdkEntered = new CountDownLatch(1);
        var sdkResult = new CompletableFuture<RecordMetadata>();
        var callback = new AtomicReference<Callback>();
        var sends = new AtomicInteger();
        var closes = new AtomicInteger();
        @SuppressWarnings("unchecked")
        var producer = (Producer<String,String>) org.mockito.Mockito.mock(Producer.class, invocation -> {
            if (invocation.getMethod().getName().equals("send")) {
                sends.incrementAndGet();
                if (invocation.getArguments().length == 2) callback.set(invocation.getArgument(1));
                sdkEntered.countDown();
                return sdkResult;
            }
            if (invocation.getMethod().getName().equals("close")) {
                assertThat(Thread.currentThread().isInterrupted()).isFalse();
                closes.incrementAndGet();
            }
            return null;
        });
        var local = access(11L,12L,"broker:9092","PLAINTEXT","NONE",BrokerCredentials.none());
        var owner = local.owner();
        var current = new AtomicBoolean(true);
        var key = new ConnectionAccess.Key(owner,11L,12L,new ConnectionAccess.Generation(13L,1L,1L,1L));
        var guarded = new ConnectionAccess(key,local.settings(),local.lease(),() -> {
            if (!current.get()) throw new IllegalStateException("retired");
        });
        var channel = new MessageChannel("jobs",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,
                new MessageDestination(Map.of("topic","jobs")));
        var reference = new MessageTargetReference(owner,14L,11L,12L);
        var target = new ResolvedMessageTarget(reference,channel,owner,guarded.settings());
        var frame = new MessageEnvelope(ExecutionScope.APP,"msg-1","jobs","job-1",MessageBrokerType.KAFKA,1L,owner.appId(),
                "trace",Map.of(),"{}",Instant.EPOCH,reference);
        var fixture = org.mockito.Mockito.mock(BrokerClientFactory.class);
        org.mockito.Mockito.doCallRealMethod().when(fixture).openProducer(org.mockito.ArgumentMatchers.eq(guarded),
                org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(fixture.brokerType()).thenReturn(MessageBrokerType.KAFKA);
        org.mockito.Mockito.when(fixture.openProducer(guarded)).thenReturn(KafkaBrokerClientFactory.producerHandle(producer,Duration.ofSeconds(1)));
        try (var registry = new MessagingClientRegistry(List.of(fixture),(ignoredTarget,ignoredFrame) -> guarded,
                Clock.systemUTC(),1,Duration.ofMinutes(1))) {
            var sending = new FutureTask<>(() -> {
                registry.send(target,frame);
                return Thread.currentThread().isInterrupted();
            });
            var thread = Thread.ofPlatform().start(sending);
            try {
                assertThat(sdkEntered.await(5,TimeUnit.SECONDS)).isTrue();
                thread.interrupt();
                current.set(false);
                registry.invalidateBinding(owner,13L,1L);
                assertThatThrownBy(() -> sending.get(250,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                assertThat(closes).hasValue(0);
                assertThatThrownBy(() -> registry.send(target,frame)).hasMessageContaining("CAPACITY");
                assertThat(sends).hasValue(1);
            } finally {
                var done = callback.get();
                if (done != null) done.onCompletion(null,null);
                sdkResult.complete(null);
                thread.join(Duration.ofSeconds(5));
            }
            assertThat(sending.get(5,TimeUnit.SECONDS)).isTrue();
            assertThat(closes).hasValue(1);
            assertThat(sends).hasValue(1);
        }
    }

    @Test void refusesMismatchedCredentialsAtSdkBoundary() {
        assertThatThrownBy(() -> factory.clientProperties(access(11L, 12L, "broker:9092", "SASL_PLAINTEXT", "PLAIN", BrokerCredentials.none()), "producer"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("broker:9092");
    }

    static ConnectionAccess access(Long id, Long revision, String endpoint, String protocol, String auth, BrokerCredentials credentials) {
        return new ConnectionAccess(id, revision, MetadataOwner.app(11L),
                new KafkaConnectionSettings(List.of(endpoint), protocol, auth, Duration.ofSeconds(3)), () -> credentials);
    }
}
