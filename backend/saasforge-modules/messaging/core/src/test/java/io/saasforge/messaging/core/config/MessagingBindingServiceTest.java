package io.saasforge.messaging.core.config;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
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

class MessagingBindingServiceTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-06T03:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(2000);
    private final MessagingConfigurationServiceTest.MemoryConnections connections = new MessagingConfigurationServiceTest.MemoryConnections();
    private final MemoryBindings bindings = new MemoryBindings();
    private final List<MessagingConfigurationAction> actions = new ArrayList<>();
    private final MessagingConnectionService connectionService = new MessagingConnectionService(connections, actions::add, clock, ids::incrementAndGet, settings -> { });
    private final MessagingBindingService service = new MessagingBindingService(bindings, connections, actions::add,
            (context, owner, channel, connection) -> { throw MessagingConfigurationErrors.forbidden(); },
            code -> new MessagingChannelDefinition(code, "async-job".equals(code)), clock, ids::incrementAndGet);

    @Test
    void switchingDefaultChangesOnlyTheSelectedAppsFutureTarget() {
        var one = connection(11L, "one", "one:9092");
        var two = connection(22L, "two", "two:9092");
        var a = activeBinding(11L, "jobs-a", one, "jobs-a");
        var b = activeBinding(11L, "jobs-b", one, "jobs-b");
        var other = activeBinding(22L, "jobs-a", two, "jobs-other");
        service.setDefault(MessagingConfigurationServiceTest.context(11L), a.owner(), a.id(), a.versionNo());
        service.setDefault(MessagingConfigurationServiceTest.context(22L), other.owner(), other.id(), other.versionNo());

        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), b.owner(), b.id(), b.versionNo());

        assertThat(bindings.findDefault(a.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(b.id());
        assertThat(bindings.find(a.owner(), a.id())).get().extracting(MessagingBinding::defaultTarget).isEqualTo(false);
        assertThat(bindings.findDefault(other.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(other.id());
        assertThat(selected.defaultTarget()).isTrue();
        assertThat(bindings.findRevision(a.owner(), a.activeRevisionId())).get()
                .extracting(MessagingBindingRevision::destination).isEqualTo(new TopicDestination("jobs-a", null, null));
    }

    @Test
    void aDraftTargetCanReferenceADisabledConnectionButCannotBeActivated() {
        var owner = MetadataOwner.app(11L);
        var c = connectionService.create(MessagingConfigurationServiceTest.context(11L), owner, "cold", "Cold",
                new KafkaConnectionSettings(List.of("cold:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.clear());
        var reference = new ConnectionRevisionReference(owner, connections.revisions(owner, c.id()).getFirst().id());
        var b = service.create(MessagingConfigurationServiceTest.context(11L), owner, "jobs", "Jobs", "async-job",
                reference, new TopicDestination("jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX);
        var rev = bindings.revisions(owner, b.id(), 1, 20).items().getFirst();

        assertThatThrownBy(() -> service.activate(MessagingConfigurationServiceTest.context(11L), owner, b.id(), b.versionNo(), rev.id()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("UNAVAILABLE");
        assertThat(bindings.find(owner, b.id())).get().extracting(MessagingBinding::activeRevisionId).isNull();
    }

    @Test
    void aConnectionFromAnotherAppCannotBeHiddenInsideATargetReference() {
        var other = connection(22L, "other", "other:9092");
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(11L), MetadataOwner.app(11L),
                "forged", "Forged", "async-job", other, new TopicDestination("jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("FORBIDDEN");
        assertThat(bindings.heads).isEmpty();
    }

    @Test
    void reliableChannelCannotBeConfiguredForDirectDelivery() {
        var c = connection(11L, "one", "one:9092");
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(11L), MetadataOwner.app(11L),
                "unsafe", "Unsafe", "async-job", c, new TopicDestination("jobs", null, null), MessagePublishMode.DIRECT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(bindings.heads).isEmpty();
    }

    @Test
    void anUnactivatedConnectionRevisionCannotBecomeAnExecutableTarget() {
        var original = connection(11L, "one", "one:9092");
        var priorRevision = connections.findRevision(original.owner(), original.revisionId()).orElseThrow();
        var parent = connections.find(original.owner(), priorRevision.connectionId()).orElseThrow();
        connectionService.revise(MessagingConfigurationServiceTest.context(11L), parent.owner(), parent.id(), parent.versionNo(),
                "Unapproved endpoint", new KafkaConnectionSettings(List.of("draft:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.keep());
        var draft = connections.revisions(parent.owner(), parent.id()).getLast();
        var b = service.create(MessagingConfigurationServiceTest.context(11L), parent.owner(), "draft-target", "Draft", "async-job",
                new ConnectionRevisionReference(parent.owner(), draft.id()), new TopicDestination("jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX);
        var targetRevision = bindings.revisions(parent.owner(), b.id(), 1, 20).items().getFirst();

        assertThatThrownBy(() -> service.activate(MessagingConfigurationServiceTest.context(11L), b.owner(), b.id(), b.versionNo(), targetRevision.id()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("UNAVAILABLE");
    }

    @Test
    void anAlreadyActivatedOldConnectionRevisionRemainsUsableAfterAConfigurationSwitch() {
        var original = connection(11L, "one", "one:9092");
        var old = connections.findRevision(original.owner(), original.revisionId()).orElseThrow();
        var parent = connections.find(original.owner(), old.connectionId()).orElseThrow();
        var changed = connectionService.revise(MessagingConfigurationServiceTest.context(11L), parent.owner(), parent.id(), parent.versionNo(),
                "New configuration", new KafkaConnectionSettings(List.of("new:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.keep());
        connectionService.activate(MessagingConfigurationServiceTest.context(11L), changed.owner(), changed.id(), changed.versionNo(),
                connections.revisions(changed.owner(), changed.id()).getLast().id());

        var target = activeBinding(11L, "old-target", original, "old-jobs");
        assertThat(bindings.findRevision(ownerOf(target), target.activeRevisionId())).get()
                .extracting(value -> value.connection().revisionId()).isEqualTo(original.revisionId());
    }

    @Test
    void savingADraftDoesNotRerouteTheDefaultAndDisablingRetainsItsIdentity() {
        var c = connection(11L, "one", "one:9092");
        var active = activeBinding(11L, "jobs", c, "old-jobs");
        active = service.setDefault(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());
        var draft = service.revise(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo(),
                "New name", c, new TopicDestination("new-jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX);
        assertThat(draft.activeRevisionId()).isEqualTo(active.activeRevisionId());
        assertThat(bindings.findDefault(active.owner(), "async-job")).get().extracting(MessagingBinding::activeRevisionId).isEqualTo(active.activeRevisionId());
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), draft.owner(), draft.id(), draft.versionNo());
        int count = actions.size();
        assertThat(disabled.defaultTarget()).isTrue();
        assertThat(bindings.findDefault(active.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(active.id());
        assertThat(service.disable(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo())).isEqualTo(disabled);
        assertThat(actions).hasSize(count);
        assertThat(service.activate(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo(), disabled.activeRevisionId()).defaultTarget()).isTrue();
    }

    @Test
    void archivePreservesHistoryButRejectsReferencesAndActiveTargets() {
        var active = activeBinding(11L, "jobs", connection(11L, "one", "one:9092"), "jobs");
        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo())).isInstanceOf(ApplicationException.class);
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());
        bindings.referenced.add(active.id());
        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo())).isInstanceOf(ApplicationException.class);
        bindings.referenced.clear();
        var archived = service.archive(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo());
        assertThat(archived.status()).isEqualTo(MessagingConfigurationStatus.ARCHIVED);
        assertThat(bindings.findRevision(active.owner(), active.activeRevisionId())).isPresent();
        assertThatThrownBy(() -> service.activate(MessagingConfigurationServiceTest.context(11L), archived.owner(), archived.id(), archived.versionNo(), archived.activeRevisionId())).isInstanceOf(ApplicationException.class);
    }

    private static MetadataOwner ownerOf(MessagingBinding value) { return value.owner(); }

    @Test
    void disablingTheDefaultPreservesTheExplicitSelectionAndItsRevision() {
        var connection = connection(11L, "primary", "one:9092");
        var active = activeBinding(11L, "jobs", connection, "jobs");
        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());

        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), selected.owner(), selected.id(), selected.versionNo());

        assertThat(disabled.defaultTarget()).isTrue();
        assertThat(disabled.status()).isEqualTo(MessagingConfigurationStatus.DISABLED);
        assertThat(disabled.activeRevisionId()).isEqualTo(active.activeRevisionId());
        assertThat(disabled.createdBy()).isEqualTo(active.createdBy());
        assertThat(actions.getLast().action()).isEqualTo(MessagingConfigurationActionType.DISABLE);
    }

    @Test
    void archivingAnUnavailableDefaultRequiresExplicitCancellationFirst() {
        var connection = connection(11L, "primary", "one:9092");
        var active = activeBinding(11L, "jobs", connection, "jobs");
        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), selected.owner(), selected.id(), selected.versionNo());

        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo()))
                .isInstanceOf(ApplicationException.class);
        assertThat(bindings.find(disabled.owner(), disabled.id()).orElseThrow().status()).isEqualTo(MessagingConfigurationStatus.DISABLED);
    }

    @Test
    void clearingTheDefaultPreservesItsCreatorAndRecordsOneTrustedAction() {
        var active = activeBinding(11L, "jobs", connection(11L, "primary", "one:9092"), "jobs");
        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());

        var cleared = service.clearDefault(MessagingConfigurationServiceTest.context(11L), selected.owner(), selected.id(), selected.versionNo());

        assertThat(cleared.defaultTarget()).isFalse();
        assertThat(cleared.createdBy()).isEqualTo(active.createdBy());
        assertThat(cleared.updatedBy()).isEqualTo(9001L);
        assertThat(cleared.versionNo()).isEqualTo(selected.versionNo() + 1);
        var action = actions.getLast();
        assertThat(action.action()).isEqualTo(MessagingConfigurationActionType.SET_DEFAULT);
        assertThat(action.beforeRevisionId()).isEqualTo(selected.activeRevisionId());
        assertThat(action.afterRevisionId()).isNull();
        assertThat(action.actorId()).isEqualTo(9001L);
        int actionCount = actions.size();
        assertThat(service.clearDefault(MessagingConfigurationServiceTest.context(11L), cleared.owner(), cleared.id(), cleared.versionNo())).isEqualTo(cleared);
        assertThat(actions).hasSize(actionCount);
        assertThatThrownBy(() -> service.clearDefault(MessagingConfigurationServiceTest.context(11L), cleared.owner(), cleared.id(), selected.versionNo()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("CONFLICT");
    }

    @Test
    void clearingAnotherTargetCannotCancelTheConfiguredDefaultOrCrossApps() {
        var connection = connection(11L, "primary", "one:9092");
        var active = activeBinding(11L, "jobs", connection, "jobs");
        var other = activeBinding(11L, "other", connection, "other");
        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), active.owner(), active.id(), active.versionNo());

        service.clearDefault(MessagingConfigurationServiceTest.context(11L), other.owner(), other.id(), other.versionNo());

        assertThat(bindings.findDefault(active.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(active.id());
        assertThatThrownBy(() -> service.clearDefault(MessagingConfigurationServiceTest.context(22L), selected.owner(), selected.id(), selected.versionNo()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("FORBIDDEN");
    }

    @Test
    void anUnavailableDefaultCanBeReplacedAfterItsOldConnectionWasArchived() {
        var oldConnection = connection(11L, "old", "old:9092");
        var old = activeBinding(11L, "old-jobs", oldConnection, "old-jobs");
        var selected = service.setDefault(MessagingConfigurationServiceTest.context(11L), old.owner(), old.id(), old.versionNo());
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), selected.owner(), selected.id(), selected.versionNo());
        var oldRoot = connections.find(oldConnection.owner(), connections.findRevision(oldConnection.owner(), oldConnection.revisionId()).orElseThrow().connectionId()).orElseThrow();
        var disabledConnection = connectionService.disable(MessagingConfigurationServiceTest.context(11L), oldRoot.owner(), oldRoot.id(), oldRoot.versionNo());
        connectionService.archive(MessagingConfigurationServiceTest.context(11L), oldRoot.owner(), oldRoot.id(), disabledConnection.versionNo());
        var replacement = activeBinding(11L, "new-jobs", connection(11L, "new", "new:9092"), "new-jobs");

        var next = service.setDefault(MessagingConfigurationServiceTest.context(11L), replacement.owner(), replacement.id(), replacement.versionNo());

        assertThat(next.defaultTarget()).isTrue();
        assertThat(bindings.find(disabled.owner(), disabled.id()).orElseThrow().defaultTarget()).isFalse();
        assertThat(bindings.findDefault(next.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(next.id());
    }

    private ConnectionRevisionReference connection(Long app, String code, String endpoint) {
        var owner = MetadataOwner.app(app);
        var c = connectionService.create(MessagingConfigurationServiceTest.context(app), owner, code, code,
                new KafkaConnectionSettings(List.of(endpoint), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.clear());
        var revision = connections.revisions(owner, c.id()).getFirst();
        connectionService.activate(MessagingConfigurationServiceTest.context(app), owner, c.id(), c.versionNo(), revision.id());
        return new ConnectionRevisionReference(owner, revision.id());
    }
    private MessagingBinding activeBinding(Long app, String code, ConnectionRevisionReference c, String topic) {
        var owner = MetadataOwner.app(app);
        var b = service.create(MessagingConfigurationServiceTest.context(app), owner, code, code, "async-job", c,
                new TopicDestination(topic, null, null), MessagePublishMode.RELIABLE_OUTBOX);
        return service.activate(MessagingConfigurationServiceTest.context(app), owner, b.id(), b.versionNo(),
                bindings.revisions(owner, b.id(), 1, 20).items().getFirst().id());
    }

    static final class MemoryBindings implements MessagingBindingRepository {
        final Map<Long, MessagingBinding> heads = new LinkedHashMap<>();
        final Map<Long, MessagingBindingRevision> revisions = new LinkedHashMap<>();
        final java.util.Set<Long> referenced = new java.util.HashSet<>();
        final java.util.Set<Long> activated = new java.util.HashSet<>();
        @Override public Optional<MessagingBinding> find(MetadataOwner owner, Long id) { return Optional.ofNullable(heads.get(id)).filter(v -> v.owner().equals(owner)); }
        @Override public Optional<MessagingBinding> lock(MetadataOwner owner, Long id) { return find(owner, id); }
        @Override public Optional<MessagingBinding> findByCode(MetadataOwner owner, String code) { return heads.values().stream().filter(v -> v.owner().equals(owner) && v.code().equals(code)).findFirst(); }
        @Override public Optional<MessagingBinding> findDefault(MetadataOwner owner, String channel) { return heads.values().stream().filter(v -> v.owner().equals(owner) && v.channelCode().equals(channel) && v.defaultTarget()).findFirst(); }
        @Override public void lockDefaultChannel(MetadataOwner owner, String channel) { }
        @Override public void insert(MessagingBinding value) { heads.put(value.id(), value); if (value.status() == MessagingConfigurationStatus.ACTIVE) activated.add(value.activeRevisionId()); }
        @Override public boolean update(MessagingBinding value, long expected) { if (heads.get(value.id()).versionNo() != expected) return false; heads.put(value.id(), value); if (value.status() == MessagingConfigurationStatus.ACTIVE) activated.add(value.activeRevisionId()); return true; }
        @Override public boolean wasActivated(MetadataOwner owner, Long id, Long revision) { return find(owner, id).isPresent() && findRevision(owner, revision).filter(v -> v.bindingId().equals(id)).isPresent() && activated.contains(revision); }
        @Override public void insertRevision(MessagingBindingRevision value) { revisions.put(value.id(), value); }
        @Override public Optional<MessagingBindingRevision> findRevision(MetadataOwner owner, Long id) { return Optional.ofNullable(revisions.get(id)).filter(v -> v.owner().equals(owner)); }
        @Override public MessagingPage<MessagingBindingRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) { var rows = revisions.values().stream().filter(v -> v.owner().equals(owner) && v.bindingId().equals(id)).sorted(Comparator.comparingLong(MessagingBindingRevision::revisionNo).reversed()).toList(); return new MessagingPage<>(rows.stream().skip((long)(pageNo-1)*pageSize).limit(pageSize).toList(), rows.size(), pageNo, pageSize); }
        @Override public MessagingPage<MessagingBinding> page(MetadataOwner owner, MessagingConfigurationQuery q) { var rows = heads.values().stream().filter(v -> v.owner().equals(owner)).toList(); return new MessagingPage<>(rows, rows.size(), q.pageNo(), q.pageSize()); }
        @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return referenced.contains(id); }
    }
}
