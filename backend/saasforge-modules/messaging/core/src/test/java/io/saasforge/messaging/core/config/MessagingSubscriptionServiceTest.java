package io.saasforge.messaging.core.config;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingSubscriptionServiceTest {
    private final MetadataOwner owner = MetadataOwner.app(11L);
    private final Instant now = Instant.parse("2026-11-06T03:00:00Z");
    private final MessagingConfigurationServiceTest.MemoryConnections connections = new MessagingConfigurationServiceTest.MemoryConnections();
    private final MessagingBindingServiceTest.MemoryBindings bindings = new MessagingBindingServiceTest.MemoryBindings();
    private final MemorySubscriptions subscriptions = new MemorySubscriptions();
    private final List<MessagingConfigurationAction> actions = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(4000);
    private final MessagingSubscriptionService service = new MessagingSubscriptionService(subscriptions, bindings, connections, actions::add, code -> new MessagingHandlerDefinition(code, "async-job"), Clock.fixed(now, ZoneOffset.UTC), ids::incrementAndGet, settings -> { });

    @Test void explicitDrainPreservesAnActiveConsumerAndRecordsItsTrustedAction() {
        var target=target("async-job",MessageBrokerType.KAFKA);
        var context=MessagingConfigurationServiceTest.context(11L);
        var root=service.create(context,owner,"drain-worker","Drain worker","workers",target,
                new SubscriptionSettings("async-job","jobs",null,null,MessagingInitialPosition.EARLIEST,1));
        var revision=subscriptions.revisions(owner,root.id(),1,1).items().getFirst();
        root=service.activate(context,owner,root.id(),root.versionNo(),revision.id());
        var drained=service.drain(context,owner,root.id(),root.versionNo());
        assertThat(drained.status()).isEqualTo(MessagingConfigurationStatus.ACTIVE);
        assertThat(drained.activeRevisionId()).isEqualTo(revision.id());
        assertThat(drained.versionNo()).isEqualTo(root.versionNo()+1);
        assertThat(actions.getLast().action().name()).isEqualTo("DRAIN");
        assertThat(actions.getLast().actorId()).isEqualTo(context.actor().actorId());
        var before=actions.size();
        long staleVersion=root.versionNo();Long id=root.id();
        assertThatThrownBy(() -> service.drain(context,owner,id,staleVersion)).isInstanceOf(ApplicationException.class);
        assertThat(actions).hasSize(before);
    }

    @Test void rejectsRabbitSubscriptionWithoutReadOnlyManagementVerificationConfiguration() {
        var reference=target("async-job",MessageBrokerType.RABBITMQ);
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(11L),owner,"rabbit-worker","Worker","workers",reference,
                new SubscriptionSettings("async-job",null,"jobs","work",MessagingInitialPosition.NONE,1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("management endpoint");
        assertThat(subscriptions.heads).isEmpty();
    }

    @Test
    void newSubscriptionDefaultsItsWorkerGroupWhenOmitted() {
        var context = MessagingConfigurationServiceTest.context(11L);
        var target = target("async-job", MessageBrokerType.KAFKA);
        var settings = new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1);
        var created = service.create(context, owner, "worker", "Worker", null, target, settings);
        var revision = subscriptions.revisions(owner, created.id(), 1, 1).items().getFirst();

        assertThat(created.workerGroup()).isEqualTo("default");
        assertThat(revision.workerGroup()).isEqualTo("default");
    }

    @Test
    void omittingWorkerGroupDuringRevisionKeepsTheLatestAssignedGroup() {
        var context = MessagingConfigurationServiceTest.context(11L);
        var target = target("async-job", MessageBrokerType.KAFKA);
        var settings = new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1);
        var created = service.create(context, owner, "worker", "Worker", "pool-a", target, settings);
        var draft = service.revise(context, owner, created.id(), created.versionNo(), "Worker", "pool-b", target, settings);
        service.revise(context, owner, draft.id(), draft.versionNo(), "Renamed", null, target, settings);

        assertThat(subscriptions.revisions(owner, created.id(), 1, 1).items().getFirst().workerGroup()).isEqualTo("pool-b");
    }

    @Test
    void activatingAStoredSubscriptionKeepsAStablePhysicalGroupAcrossMetadataRevisions() {
        var target = target("async-job", MessageBrokerType.KAFKA);
        var settings = new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 2);
        var created = service.create(MessagingConfigurationServiceTest.context(11L), owner, "worker", "Worker",
                "pool-a", target, settings);
        var first = subscriptions.revisions(owner, created.id(), 1, 20).items().getFirst();
        var active = service.activate(MessagingConfigurationServiceTest.context(11L), owner, created.id(), created.versionNo(), first.id());
        var draft = service.revise(MessagingConfigurationServiceTest.context(11L), owner, active.id(), active.versionNo(),
                "Renamed", "pool-b", target, settings);
        var next = subscriptions.revisions(owner, created.id(), 1, 20).items().getFirst();

        assertThat(active.workerGroup()).isEqualTo("pool-a");
        assertThat(draft.workerGroup()).isEqualTo("pool-a");
        assertThat(next.workerGroup()).isEqualTo("pool-b");
        assertThat(first.physicalGroup()).isEqualTo(next.physicalGroup()).contains("app-11-");
        assertThat(first.physicalGroup()).doesNotContain("pool-a").doesNotContain("pool-b");
        assertThat(service.activate(MessagingConfigurationServiceTest.context(11L), owner, draft.id(), draft.versionNo(), next.id()).workerGroup())
                .isEqualTo("pool-b");
    }

    @Test
    void aHandlerRegisteredForAnotherChannelCannotConsumeThisTarget() {
        var target = target("domain-event", MessageBrokerType.KAFKA);
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(11L), owner, "wrong", "Wrong",
                "workers", target, new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(subscriptions.heads).isEmpty();
    }

    @Test
    void appSubscriptionCannotUseATargetOwnedByAnotherApp() {
        target("async-job", MessageBrokerType.KAFKA);
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(22L), MetadataOwner.app(22L),
                "wrong", "Wrong", "workers", new BindingRevisionReference(owner, 102L),
                new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1)))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("FORBIDDEN");
        assertThat(subscriptions.heads).isEmpty();
    }

    @Test
    void groupOrTopicIdentityChangesRequireANewSubscription() {
        var target = target("async-job", MessageBrokerType.KAFKA);
        var settings = new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1);
        var created = service.create(MessagingConfigurationServiceTest.context(11L), owner, "worker", "Worker", "pool-a", target, settings);

        assertThatThrownBy(() -> service.revise(MessagingConfigurationServiceTest.context(11L), owner, created.id(), created.versionNo(),
                "Different group", "pool-a", target,
                new SubscriptionSettings("async-job", "other-group", null, null, MessagingInitialPosition.EARLIEST, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(subscriptions.revisions(owner, created.id(), 1, 20).items()).hasSize(1);
    }

    @Test
    void anUnactivatedTargetRevisionCannotStartAConsumer() {
        target("async-job", MessageBrokerType.KAFKA);
        bindings.insertRevision(new MessagingBindingRevision(103L, owner, 101L, 2, new ConnectionRevisionReference(owner, 2L),
                1L, MessageBrokerType.KAFKA, new TopicDestination("unapproved-topic", null, null), MessagePublishMode.RELIABLE_OUTBOX, 9001L, now));
        var created = service.create(MessagingConfigurationServiceTest.context(11L), owner, "draft", "Draft", "workers",
                new BindingRevisionReference(owner, 103L), new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1));
        var revision = subscriptions.revisions(owner, created.id(), 1, 20).items().getFirst();

        assertThatThrownBy(() -> service.activate(MessagingConfigurationServiceTest.context(11L), owner, created.id(), created.versionNo(), revision.id()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("UNAVAILABLE");
    }

    @Test
    void aPreviouslyActivatedTargetCanStillBeConsumedWhileANewTargetIsCurrent() {
        var original = target("async-job", MessageBrokerType.KAFKA);
        bindings.insertRevision(new MessagingBindingRevision(103L, owner, 101L, 2, new ConnectionRevisionReference(owner, 2L),
                1L, MessageBrokerType.KAFKA, new TopicDestination("new-topic", null, null), MessagePublishMode.RELIABLE_OUTBOX, 9001L, now));
        bindings.update(new MessagingBinding(101L, owner, "jobs", "Jobs", "async-job", true, MessagingConfigurationStatus.ACTIVE,
                103L, 2, 1, 9001L, now, 9001L, now), 0);
        var created = service.create(MessagingConfigurationServiceTest.context(11L), owner, "old-reader", "Old reader", "workers",
                original, new SubscriptionSettings("async-job", "old-jobs", null, null, MessagingInitialPosition.EARLIEST, 1));
        var revision = subscriptions.revisions(owner, created.id(), 1, 20).items().getFirst();

        assertThat(service.activate(MessagingConfigurationServiceTest.context(11L), owner, created.id(), created.versionNo(), revision.id()).status())
                .isEqualTo(MessagingConfigurationStatus.ACTIVE);
    }

    @Test
    void disablingAndArchivingASubscriptionRetainsItsExecutionIdentityAndHistory() {
        var target = target("async-job", MessageBrokerType.KAFKA);
        var created = service.create(MessagingConfigurationServiceTest.context(11L), owner, "worker", "Worker", "pool", target,
                new SubscriptionSettings("async-job", "jobs", null, null, MessagingInitialPosition.EARLIEST, 1));
        var revision = subscriptions.revisions(owner, created.id(), 1, 20).items().getFirst();
        var active = service.activate(MessagingConfigurationServiceTest.context(11L), owner, created.id(), created.versionNo(), revision.id());
        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), owner, active.id(), active.versionNo())).isInstanceOf(ApplicationException.class);
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), owner, active.id(), active.versionNo());
        int count = actions.size();
        assertThat(service.disable(MessagingConfigurationServiceTest.context(11L), owner, disabled.id(), disabled.versionNo())).isEqualTo(disabled);
        assertThat(actions).hasSize(count);
        subscriptions.referenced.add(active.id());
        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), owner, disabled.id(), disabled.versionNo())).isInstanceOf(ApplicationException.class);
        subscriptions.referenced.clear();
        var archived = service.archive(MessagingConfigurationServiceTest.context(11L), owner, disabled.id(), disabled.versionNo());
        assertThat(archived.activeRevisionId()).isEqualTo(revision.id());
        assertThat(subscriptions.findRevision(owner, revision.id())).contains(revision);
        assertThatThrownBy(() -> service.activate(MessagingConfigurationServiceTest.context(11L), owner, archived.id(), archived.versionNo(), revision.id())).isInstanceOf(ApplicationException.class);
    }

    private BindingRevisionReference target(String channel, MessageBrokerType broker) {
        var connection = new MessagingConnection(1L, owner, "one", "One", broker, MessagingConfigurationStatus.ACTIVE,
                2L, 1, 0, 9001L, now, 9001L, now);
        connections.insert(connection);
        connections.insertRevision(new MessagingConnectionRevision(2L, owner, 1L, 1,
                broker==MessageBrokerType.RABBITMQ ? new RabbitConnectionSettings(List.of("one:5672"),"/",false,Duration.ofSeconds(3))
                        : new KafkaConnectionSettings(List.of("one:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)),
                broker==MessageBrokerType.RABBITMQ ? new io.saasforge.security.crypto.EncryptedCredential("fixture-cipher","fixture-nonce","v1") : null,9001L,now));
        bindings.insert(new MessagingBinding(101L, owner, "jobs", "Jobs", channel, true, MessagingConfigurationStatus.ACTIVE,
                102L, 1, 0, 9001L, now, 9001L, now));
        bindings.insertRevision(new MessagingBindingRevision(102L, owner, 101L, 1, new ConnectionRevisionReference(owner, 2L),
                1L, broker, broker==MessageBrokerType.RABBITMQ ? new RabbitDestination("jobs","work") : new TopicDestination("jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX, 9001L, now));
        return new BindingRevisionReference(owner, 102L);
    }

    static final class MemorySubscriptions implements MessagingSubscriptionRepository {
        final java.util.Set<Long> referenced = new java.util.HashSet<>();
        final Map<Long, MessagingSubscription> heads = new LinkedHashMap<>();
        final Map<Long, MessagingSubscriptionRevision> revisions = new LinkedHashMap<>();
        @Override public Optional<MessagingSubscription> find(MetadataOwner owner, Long id) { return Optional.ofNullable(heads.get(id)).filter(v -> v.owner().equals(owner)); }
        @Override public Optional<MessagingSubscription> lock(MetadataOwner owner, Long id) { return find(owner, id); }
        @Override public Optional<MessagingSubscription> findByCode(MetadataOwner owner, String code) { return heads.values().stream().filter(v -> v.owner().equals(owner) && v.code().equals(code)).findFirst(); }
        @Override public void insert(MessagingSubscription value) { heads.put(value.id(), value); }
        @Override public boolean update(MessagingSubscription value, long expected) { if (heads.get(value.id()).versionNo() != expected) return false; heads.put(value.id(), value); return true; }
        @Override public void insertRevision(MessagingSubscriptionRevision value) { revisions.put(value.id(), value); }
        @Override public Optional<MessagingSubscriptionRevision> findRevision(MetadataOwner owner, Long id) { return Optional.ofNullable(revisions.get(id)).filter(v -> v.owner().equals(owner)); }
        @Override public MessagingPage<MessagingSubscriptionRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) { var rows = revisions.values().stream().filter(v -> v.owner().equals(owner) && v.subscriptionId().equals(id)).sorted(Comparator.comparingLong(MessagingSubscriptionRevision::revisionNo).reversed()).toList(); return new MessagingPage<>(rows.stream().skip((long)(pageNo-1)*pageSize).limit(pageSize).toList(), rows.size(), pageNo, pageSize); }
        @Override public MessagingPage<MessagingSubscription> page(MetadataOwner owner, MessagingConfigurationQuery q) { var rows = heads.values().stream().filter(v -> v.owner().equals(owner)).toList(); return new MessagingPage<>(rows, rows.size(), q.pageNo(), q.pageSize()); }
        @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return referenced.contains(id); }
    }
}
