package io.saasforge.fileparsing.application.delivery;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.fileparsing.adapter.delivery.FileParseCompletionEventPublisher;
import io.saasforge.fileparsing.adapter.delivery.FileParseHttpDeliveryJobHandler;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.net.URI;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

class FileParseCompletionDeliveryTest {
    private static final Instant NOW = Instant.parse("2026-10-23T01:02:03Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AppContextResolver APPS = id -> new AppContext(id, "app-" + id, "App " + id, 1);
    private static final String DIGEST = "a".repeat(64);
    private static final byte[] SECRET = "test-secret-never-persist".getBytes(StandardCharsets.UTF_8);

    @Test
    void routesThroughOutboxAndEnqueuesOneScopedJobPerSubscriptionOnRedelivery() {
        var fixture = new Jobs();
        var subscription = subscription(URI.create("https://callback.invalid/private?tag=example"));
        var registry = registry(List.of(subscription,
                subscription(22L, 20L, 1L, "other-app", URI.create("https://other.invalid"), 0),
                subscription(23L, 10L, 2L, "other-tenant", URI.create("https://other.invalid"), 0)));
        var listener = new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper());
        List<EventEnvelope> outbox = new ArrayList<>();
        var eventPublisher = new DefaultEventPublisher(List.of(listener), (name, envelope) -> {},
                new OutboxEventPublisher() {
                    public void enqueue(String name, EventEnvelope envelope) { outbox.add(envelope); }
                    public void enqueueRequired(String name, EventEnvelope envelope) { enqueue(name, envelope); }
                }, () -> "event-1", CLOCK);
        var publisher = new FileParseCompletionEventPublisher(eventPublisher, APPS);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { publisher.publish(fact()); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        assertThat(fixture.jobs).isEmpty();
        assertThat(outbox).hasSize(1);
        listener.onEvent(outbox.getFirst());
        listener.onEvent(outbox.getFirst());
        assertThat(fixture.jobs).hasSize(1);
        AsyncJob job = fixture.jobs.getFirst();
        assertThat(job.tenantId()).isEqualTo(1L);
        assertThat(job.sourceAppId()).isEqualTo(10L);
        assertThat(job.idempotencyKey()).contains("event-1", "business-a");
        assertThat(job.payload()).containsEntry("subscriptionId", "21").containsEntry("subscriptionVersion", "0")
                .containsEntry("bindingGeneration", "3").containsEntry("materialVersion", "4");
        assertThat(job.payload().toString()).doesNotContain("https://", "tag=example", "secret-ref", "test-secret");
        assertThat(job.payload().get("canonicalBody").toString()).contains("\"resultId\":\"4\"", "\"sourceAppId\":\"10\"");
    }

    @Test
    void rejectsConflictingCanonicalBodyReturnedByConcurrentSubmission() {
        var fixture = new Jobs();
        var registered = registry(List.of(subscription(URI.create("https://callback.invalid"))));
        var listener = new FileParseCompletionDeliveryListener(registered, CREDENTIALS, fixture.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper());
        var original = envelope();
        var competingBody = new java.util.LinkedHashMap<>(original.payload());
        competingBody.put("resultId", "88");
        var competing = new EventEnvelope(original.eventId(), original.eventType(), original.schemaVersion(),
                original.aggregateType(), original.aggregateId(), original.occurredAt(), competingBody, original.context());
        var competingJobs = new Jobs();
        new FileParseCompletionDeliveryListener(registered, CREDENTIALS, competingJobs.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper()).onEvent(competing);
        fixture.onSubmissionLock = () -> fixture.jobs.add(competingJobs.jobs.getFirst());
        assertThatThrownBy(() -> listener.onEvent(original)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("file parse delivery identity already used");
    }

    @Test
    void rejectsTheConflictingWinnerEvenIfTheOwnerBecameIneligibleWhileWaitingForItsLock() {
        var fixture = new Jobs();
        var registered = registry(List.of(subscription(URI.create("https://callback.invalid"))));
        var original = envelope();
        var competingBody = new java.util.LinkedHashMap<>(original.payload());
        competingBody.put("resultId", "88");
        var competing = new EventEnvelope(original.eventId(), original.eventType(), original.schemaVersion(),
                original.aggregateType(), original.aggregateId(), original.occurredAt(), competingBody, original.context());
        var competingJobs = new Jobs();
        new FileParseCompletionDeliveryListener(registered, CREDENTIALS, competingJobs.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper()).onEvent(competing);
        var changedOwner = mock(FileParseDeliveryCredentials.class);
        when(changedOwner.admit(any(), any())).thenAnswer(call -> {
            fixture.jobs.add(competingJobs.jobs.getFirst());
            return Optional.empty();
        });
        var listener = new FileParseCompletionDeliveryListener(registered, changedOwner, fixture.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper());
        assertThatThrownBy(() -> listener.onEvent(original)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("file parse delivery identity already used");
    }

    @Test
    void skipsIneligibleSubscriptionsForAnOverBudgetAdoptedEvent() {
        var fixture = new Jobs();
        var registered = registry(List.of(adoptedSubscription(false),
                subscription(22L, 10L, 1L, "other-kind", URI.create("https://callback.invalid"), 0)));
        var listener = new FileParseCompletionDeliveryListener(registered, CREDENTIALS, fixture.service, APPS,
                minimumBodyBudget(), new JsonMapper(), FileParseCompletionFact.Kind.ADOPTED);

        listener.onEvent(adoptedEnvelope());

        assertThat(fixture.jobs).isEmpty();
    }

    @Test
    void dedupesAPreviouslyAcceptedEventAfterTheBodyBudgetShrinks() {
        var fixture = new Jobs();
        var registered = registry(List.of(adoptedSubscription(true)));
        var properties = new FileParseDeliveryProperties();
        var listener = new FileParseCompletionDeliveryListener(registered, CREDENTIALS, fixture.service, APPS,
                properties, new JsonMapper(), FileParseCompletionFact.Kind.ADOPTED);
        var event = adoptedEnvelope();
        listener.onEvent(event);
        var accepted = fixture.jobs.getFirst();
        properties.setMaxBodyBytes(512);

        listener.onEvent(event);

        assertThat(fixture.jobs).containsExactly(accepted);
    }

    @Test
    void dedupesAMatchingWinnerCommittedWhileWaitingForTheEligibleOwner() {
        var fixture = new Jobs();
        var registered = registry(List.of(adoptedSubscription(true)));
        var event = adoptedEnvelope();
        new FileParseCompletionDeliveryListener(registered, CREDENTIALS, fixture.service, APPS,
                new FileParseDeliveryProperties(), new JsonMapper(), FileParseCompletionFact.Kind.ADOPTED)
                .onEvent(event);
        var winner = fixture.jobs.removeFirst();
        fixture.onSubmissionLock = () -> { throw new AssertionError("the racing winner already owns the delivery"); };
        var waitingOwner = mock(FileParseDeliveryCredentials.class);
        when(waitingOwner.admit(any(), any())).thenAnswer(call -> {
            fixture.jobs.add(winner);
            return CREDENTIALS.admit(call.getArgument(0), call.getArgument(1));
        });
        var listener = new FileParseCompletionDeliveryListener(registered, waitingOwner, fixture.service, APPS,
                minimumBodyBudget(), new JsonMapper(), FileParseCompletionFact.Kind.ADOPTED);

        listener.onEvent(event);

        assertThat(fixture.jobs).containsExactly(winner);
    }

    @Test
    void refusesANewEligibleDeliveryAboveTheBodyBudget() {
        var fixture = new Jobs();
        var subscription = adoptedSubscription(true);
        var event = adoptedEnvelope();
        var properties = minimumBodyBudget();
        var mapper = new JsonMapper();
        var payload = FileParseDeliveryJobPayload.fromEvent(event, subscription.code(), APPS, mapper);
        assertThat(payload.canonicalBody().getBytes(StandardCharsets.UTF_8).length)
                .isGreaterThan(properties.getMaxBodyBytes());
        var listener = new FileParseCompletionDeliveryListener(registry(List.of(subscription)), CREDENTIALS,
                fixture.service, APPS, properties, mapper, FileParseCompletionFact.Kind.ADOPTED);

        assertThatThrownBy(() -> listener.onEvent(event)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("file parse completion body too large");
        assertThat(fixture.jobs).isEmpty();
    }

    @Test
    void normalizedEndpointEqualsItsPersistedAsciiRepresentation() {
        var original = subscription(URI.create("https://callback.invalid/回执?tag=中文")).definition();
        var persisted = subscription(URI.create(original.endpoint().toASCIIString())).definition();
        assertThat(original).isEqualTo(persisted);
    }

    @Test
    void refusesMissingTransactionAndUnregisteredOrMismatchedApp() {
        var publisher = new FileParseCompletionEventPublisher((event, context) -> { throw new AssertionError(); }, APPS);
        assertThatThrownBy(() -> publisher.publish(fact())).isInstanceOf(IllegalStateException.class);
        var mismatch = new FileParseCompletionEventPublisher((event, context) -> { throw new AssertionError(); }, id -> APPS.requireAppContext(20L));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThatThrownBy(() -> mismatch.publish(fact())).isInstanceOf(IllegalArgumentException.class); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void validatesSafeFactReferencesAndRequiredAdoptionIdentity() {
        assertThatThrownBy(() -> new FileParseCompletionFact(new FileParseExecutionScope(1L, 10L, 3L),
                FileParseCompletionFact.Kind.ADOPTED, 4L, 5L, null, DIGEST, "ADOPTED", NOW,
                "review:6", "trace-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseCompletionFact(new FileParseExecutionScope(1L, 10L, 3L),
                FileParseCompletionFact.Kind.CANDIDATE_READY, 4L, 5L, null, DIGEST, "READY", NOW,
                "https://secret.invalid/token", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sendsCanonicalSignedBodyWithStableEventIdentityAndOnlyAcknowledgesDelivery() throws Exception {
        AtomicReference<String> received = new AtomicReference<>();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> eventId = new AtomicReference<>();
        AtomicReference<String> timestamp = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/callback", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            signature.set(exchange.getRequestHeaders().getFirst("X-File-Parse-Signature"));
            eventId.set(exchange.getRequestHeaders().getFirst("X-File-Parse-Event-Id"));
            timestamp.set(exchange.getRequestHeaders().getFirst("X-File-Parse-Timestamp"));
            exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        server.start();
        try {
            var fixture = new Jobs();
            var registry = registry(List.of(subscription(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/callback"))));
            var listener = new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS,
                    new FileParseDeliveryProperties(), new JsonMapper());
            listener.onEvent(envelope());
            var handler = handler(registry, new FileParseDeliveryProperties());
            AsyncJobResult result = handler.handle(fixture.jobs.getFirst());
            assertThat(result.succeeded()).isTrue();
            assertThat(result.resultPayload()).containsEntry("deliveryStatus", "ACKNOWLEDGED");
            assertThat(result.resultPayload()).doesNotContainKey("adopted");
            assertThat(eventId.get()).isEqualTo("event-1");
            assertThat(timestamp.get()).isEqualTo(Long.toString(NOW.getEpochSecond()));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
            assertThat(signature.get()).isEqualTo("sha256=" + HexFormat.of().formatHex(mac.doFinal(
                    (timestamp.get() + "." + received.get()).getBytes(StandardCharsets.UTF_8))));
        } finally { server.stop(0); }
    }

    @Test
    void queuedDeliveryCannotAuthenticateReplacementTargetUnderSameCode() throws Exception {
        var received = new AtomicLong();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/replacement", exchange -> {
            received.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            var fixture = new Jobs();
            var properties = new FileParseDeliveryProperties();
            var original = registry(List.of(subscription(
                    URI.create("https://original.invalid/callback"))));
            new FileParseCompletionDeliveryListener(original, CREDENTIALS, fixture.service, APPS, properties, new JsonMapper())
                    .onEvent(envelope());
            var replacement = registry(List.of(subscription(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/replacement"))));
            var handler = handler(replacement, properties);
            var result = handler.handle(fixture.jobs.getFirst());
            assertThat(received.get()).isZero();
            assertThat(result.errorMessage()).isEqualTo("FILE_PARSE_DELIVERY_SUBSCRIPTION_SCOPE_MISMATCH");
            var changedGeneration = registry(List.of(subscription(21L, 10L, 1L, "business-a",
                    URI.create("https://original.invalid/callback"), 1)));
            assertThat(handler(changedGeneration, properties).handle(fixture.jobs.getFirst()).errorMessage())
                    .isEqualTo("FILE_PARSE_DELIVERY_SUBSCRIPTION_SCOPE_MISMATCH");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesHttpFailureAndTimeoutWithoutLeakingResponseOrEndpointAndRejectsStoppedSubscription() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/callback", exchange -> {
            byte[] response = "secret-response-never-persist".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try { Thread.sleep(900); exchange.sendResponseHeaders(204, -1); exchange.close(); }
            catch (Exception ignored) { exchange.close(); }
        });
        server.start();
        try {
            var fixture = new Jobs();
            var properties = new FileParseDeliveryProperties();
            properties.setRequestTimeout(Duration.ofMillis(300));
            var registry = registry(List.of(subscription(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/callback?tag=example"))));
            new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS, properties, new JsonMapper()).onEvent(envelope());
            var handler = handler(registry, properties);
            AsyncJobResult failed = handler.handle(fixture.jobs.getFirst());
            assertThat(failed.retryable()).isTrue();
            assertThat(failed.toString()).doesNotContain("hidden", "secret-response", "secret-ref", "127.0.0.1");
            var slowRegistry = registry(List.of(subscription(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow"))));
            var slowJobs = new Jobs();
            new FileParseCompletionDeliveryListener(slowRegistry, CREDENTIALS, slowJobs.service, APPS, properties,
                    new JsonMapper()).onEvent(envelope());
            AsyncJobResult timeout = handler(slowRegistry, properties).handle(slowJobs.jobs.getFirst());
            assertThat(timeout.retryable()).isTrue();
            assertThat(timeout.errorMessage()).isEqualTo("FILE_PARSE_DELIVERY_TIMEOUT");
            var stopped = registry(List.of());
            assertThat(handler(stopped, properties).handle(fixture.jobs.getFirst()).retryable()).isFalse();
        } finally { server.stop(0); }
    }

    @Test
    void rejectsPayloadScopeMismatchBeforeSending() {
        var fixture = new Jobs();
        var registry = registry(List.of(subscription(URI.create("https://callback.invalid"))));
        var listener = new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS, new FileParseDeliveryProperties(), new JsonMapper());
        Map<String, Object> payload = new java.util.LinkedHashMap<>(envelope().payload());
        payload.put("sourceAppId", "20");
        assertThatThrownBy(() -> listener.onEvent(new EventEnvelope("event-1", "file-parsing.candidate-ready", 1,
                "file-parse-request", "3", NOW, payload, envelope().context()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acknowledgesHeadersWithoutWaitingForUnboundedRemoteResponseBody() throws Exception {
        var releaseBody = new java.util.concurrent.CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/unbounded", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("prefix".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try { releaseBody.await(3, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var fixture = new Jobs();
            var registry = registry(List.of(subscription(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/unbounded"))));
            var properties = new FileParseDeliveryProperties();
            new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS, properties, new JsonMapper()).onEvent(envelope());
            var handler = handler(registry, properties);
            var future = executor.submit(() -> handler.handle(fixture.jobs.getFirst()));
            try { assertThat(future.get(700, java.util.concurrent.TimeUnit.MILLISECONDS).succeeded()).isTrue(); }
            finally { releaseBody.countDown(); }
        } finally { releaseBody.countDown(); server.stop(0); }
    }

    @Test
    void rejectsOversizedEventIdentityBeforeCreatingUnsavableIdempotencyKey() {
        var fixture = new Jobs();
        var registry = registry(List.of(subscription(URI.create("https://callback.invalid"))));
        var listener = new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS, new FileParseDeliveryProperties(), new JsonMapper());
        var original = envelope();
        assertThatThrownBy(() -> listener.onEvent(new EventEnvelope("x".repeat(160), original.eventType(), 1,
                original.aggregateType(), original.aggregateId(), NOW, original.payload(), original.context())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fixture.jobs).isEmpty();
    }

    @Test
    void rejectsCrossTenantJobBodyAndRedactsCredentialReferencesFromDiagnostics() {
        var fixture = new Jobs();
        var subscription = subscription(URI.create("https://callback.invalid/private?tag=example"));
        var registry = registry(List.of(subscription));
        var properties = new FileParseDeliveryProperties();
        new FileParseCompletionDeliveryListener(registry, CREDENTIALS, fixture.service, APPS, properties, new JsonMapper()).onEvent(envelope());
        AsyncJob original = fixture.jobs.getFirst();
        AsyncJob altered = AsyncJob.create(new SubmitAsyncJobCommand(2L, 10L, original.jobType(), original.bizType(),
                original.bizId(), original.payload(), 5), 500L, AsyncJobRequester.system(), "trace-1", NOW);
        var handler = handler(registry, properties);
        assertThat(handler.handle(altered).errorMessage()).isEqualTo("FILE_PARSE_DELIVERY_INVALID_JOB");
        assertThat(subscription.toString()).doesNotContain("secret-ref", "https://", "hidden");
        assertThat(new JsonMapper().writeValueAsString(original.payload())).doesNotContain("secret-ref", "https://", "hidden");
    }

    @Test
    void retriesRegistryFailureUsingSafeErrorWithoutPersistingExceptionDetail() {
        var fixture = new Jobs();
        var configured = registry(List.of(subscription(URI.create("https://callback.invalid"))));
        var properties = new FileParseDeliveryProperties();
        new FileParseCompletionDeliveryListener(configured, CREDENTIALS, fixture.service, APPS, properties, new JsonMapper()).onEvent(envelope());
        FileParseDeliverySubscriptionRegistry unavailable = new FileParseDeliverySubscriptionRegistry() {
            public List<FileParseDeliverySubscription> subscriptions(Long appId, Long tenantId) { return List.of(); }
            public Optional<FileParseDeliverySubscription> find(Long appId, Long tenantId, Long id) {
                throw new IllegalStateException("https://secret-endpoint.invalid?tag=example");
            }
        };
        var result = handler(unavailable, properties).handle(fixture.jobs.getFirst());
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).isEqualTo("FILE_PARSE_DELIVERY_REGISTRY_UNAVAILABLE");
        assertThat(result.toString()).doesNotContain("secret-endpoint", "hidden");
    }

    private static FileParseCompletionFact fact() {
        return new FileParseCompletionFact(new FileParseExecutionScope(1L, 10L, 3L),
                FileParseCompletionFact.Kind.CANDIDATE_READY, 4L, 5L, null, DIGEST, "READY", NOW, "job:7", "trace-1");
    }
    private static EventEnvelope envelope() {
        return new EventEnvelope("event-1", "file-parsing.candidate-ready", 1, "file-parse-request", "3", NOW,
                Map.of("requestId", "3", "resultId", "4", "candidateItemId", "5", "resultDigest", DIGEST,
                        "status", "READY", "occurredAt", NOW.toString(), "executionReference", "job:7"),
                new StandardEventContext(1L, APPS.requireAppContext(10L), "trace-1").toEventContext().values());
    }

    private static EventEnvelope adoptedEnvelope() {
        var fact = new FileParseCompletionFact(new FileParseExecutionScope(1L, 10L, Long.MAX_VALUE),
                FileParseCompletionFact.Kind.ADOPTED, Long.MAX_VALUE - 1, Long.MAX_VALUE - 2, Long.MAX_VALUE - 3,
                DIGEST, "ADOPTED", NOW, "review:" + "a".repeat(153), "trace-1");
        var event = new FileParseCompletionEvent(fact);
        return new EventEnvelope("19e1f512-7919-4094-af44-9b961aab38f7", event.eventType(), event.schemaVersion(),
                event.aggregateType(), event.aggregateId(), fact.occurredAt(), event.payload(),
                new StandardEventContext(1L, APPS.requireAppContext(10L), fact.traceId()).toEventContext().values());
    }

    private static FileParseDeliverySubscription adoptedSubscription(boolean active) {
        return new FileParseDeliverySubscription(21L, 10L, 1L, "business-a",
                new FileParseDeliverySubscription.Definition(URI.create("https://callback.invalid"),
                        Set.of(FileParseCompletionFact.Kind.ADOPTED), active, false), 0, 31L);
    }

    private static FileParseDeliveryProperties minimumBodyBudget() {
        var properties = new FileParseDeliveryProperties();
        properties.setMaxBodyBytes(512);
        return properties;
    }

    private static FileParseDeliverySubscription subscription(URI endpoint) {
        return subscription(21L, 10L, 1L, "business-a", endpoint, 0);
    }

    private static FileParseDeliverySubscription subscription(Long id, Long app, Long tenant, String code,
            URI endpoint, long version) {
        return new FileParseDeliverySubscription(id, app, tenant, code,
                new FileParseDeliverySubscription.Definition(endpoint, Set.of(FileParseCompletionFact.Kind.CANDIDATE_READY),
                        true, "http".equals(endpoint.getScheme())), version, 31L);
    }

    private static FileParseDeliverySubscriptionRegistry registry(List<FileParseDeliverySubscription> values) {
        return (app, tenant) -> values.stream().filter(value -> app.equals(value.appId()) && tenant.equals(value.tenantId())).toList();
    }

    private static final FileParseDeliveryCredentials CREDENTIALS = new FileParseDeliveryCredentials() {
        @Override public Optional<FileParseDeliveryJobPayload.Admission> admit(FileParseDeliverySubscription subscription,
                FileParseCompletionFact.Kind eventKind) {
            if (!subscription.definition().active() || !subscription.definition().kinds().contains(eventKind)) {
                return Optional.empty();
            }
            return Optional.of(new FileParseDeliveryJobPayload.Admission(subscription.id(), subscription.versionNo(),
                    subscription.definition().digest(), subscription.bindingId(), 3, 41L, 2, 4));
        }

        @Override public Lease open(AsyncJob job, FileParseDeliverySubscription subscription,
                FileParseDeliveryJobPayload.Admission accepted) {
            return new Lease() {
                public byte[] signingKey() { return SECRET.clone(); }
                public void consumePermit() { }
                public void close() { }
            };
        }
    };

    private static FileParseHttpDeliveryJobHandler handler(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryProperties properties) {
        return new FileParseHttpDeliveryJobHandler(registry, CREDENTIALS, new BoundedPinnedHttpTransport(),
                FileParseHttpDeliveryJobHandler::approvedAddresses, properties, CLOCK, new JsonMapper());
    }

    /** Store boundary only is mocked; real service enforces idempotency and creates durable job contents. */
    private static final class Jobs {
        final List<AsyncJob> jobs = new ArrayList<>();
        final AsyncJobService service;
        Runnable onSubmissionLock = () -> { };

        Jobs() {
            AsyncJobRepository repository = mock(AsyncJobRepository.class);
            when(repository.findByIdempotencyKey(any(), any(), any(), any())).thenAnswer(call -> jobs.stream()
                    .filter(job -> job.executionScope() == call.getArgument(0)
                            && job.tenantId().equals(call.getArgument(1))
                            && job.sourceAppId().equals(call.getArgument(2))
                            && job.idempotencyKey().equals(call.getArgument(3))).findFirst());
            doAnswer(call -> { onSubmissionLock.run(); return null; }).when(repository).lockSubmission(any(), any(), any(), any());
            doAnswer(call -> { jobs.add(call.getArgument(0)); return null; }).when(repository).insert(any());
            service = new AsyncJobService(repository, new AtomicLong(100)::incrementAndGet, CLOCK, AsyncJobTrigger.scheduled());
        }
    }
}
