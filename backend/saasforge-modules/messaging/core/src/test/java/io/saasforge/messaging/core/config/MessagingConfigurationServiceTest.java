package io.saasforge.messaging.core.config;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingConfigurationServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-06T03:00:00Z");
    private final MemoryConnections repository = new MemoryConnections();
    private final List<MessagingConfigurationAction> actions = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);
    private final MessagingConnectionService service = new MessagingConnectionService(repository, actions::add, Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet, settings -> { });

    @Test void globalManagementRequiresTheActualAdminPlaneAndNeverAnOrganizationOrBusinessPlatformTenant() {
        var trusted=context(11L);
        for (String type:List.of("PLATFORM","ORGANIZATION")) {
            var other=new SecurityContext(new TenantContext(1L,"other",type,"Other",1L),trusted.appContext(),trusted.actor(),
                    Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"deny-global");
            assertThatThrownBy(() -> service.create(other,MetadataOwner.global(),"denied","Denied",kafka("denied:9092"),CredentialUpdate.clear()))
                    .isInstanceOf(ApplicationException.class).hasMessageContaining("FORBIDDEN");
        }
        assertThat(actions).isEmpty();
        assertThat(service.create(trusted,MetadataOwner.global(),"allowed","Allowed",kafka("allowed:9092"),CredentialUpdate.clear()).owner()).isEqualTo(MetadataOwner.global());
    }

    @Test
    void sameConnectionCodeInTwoAppsAndGlobalKeepsThreeDistinctConfigurations() {
        var first = create(11L, "one:9092");
        var second = create(22L, "two:9092");
        var global = service.create(context(11L), MetadataOwner.global(), "events", "Global",
                kafka("shared:9092"), CredentialUpdate.clear());

        assertThat(service.get(context(11L), MetadataOwner.app(11L), first.id()).id()).isEqualTo(first.id());
        assertThat(service.get(context(22L), MetadataOwner.app(22L), second.id()).id()).isEqualTo(second.id());
        assertThat(service.get(context(11L), MetadataOwner.global(), global.id()).owner()).isEqualTo(MetadataOwner.global());
        assertThat(repository.findByCode(MetadataOwner.app(11L), "events")).get().extracting(MessagingConnection::id).isEqualTo(first.id());
        assertThat(repository.findByCode(MetadataOwner.app(22L), "events")).get().extracting(MessagingConnection::id).isEqualTo(second.id());
        assertThatThrownBy(() -> service.get(context(22L), MetadataOwner.app(22L), first.id()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("NOT_FOUND");
    }

    @Test
    void newRevisionDoesNotChangeAnAlreadyActivatedConnection() {
        var created = create(11L, "one:9092");
        var original = repository.revisions(MetadataOwner.app(11L), created.id()).getFirst();
        var active = service.activate(context(11L), created.owner(), created.id(), created.versionNo(), original.id());

        var revised = service.revise(context(11L), created.owner(), created.id(), active.versionNo(),
                "Updated", kafka("replacement:9092"), CredentialUpdate.keep());

        assertThat(revised.activeRevisionId()).isEqualTo(original.id());
        assertThat(repository.findRevision(created.owner(), original.id())).get()
                .extracting(MessagingConnectionRevision::settings).isEqualTo(kafka("one:9092"));
        assertThat(repository.revisions(created.owner(), created.id())).hasSize(2);
        assertThat(revised.createdBy()).isEqualTo(9001L);
        assertThat(revised.updatedBy()).isEqualTo(9001L);
        assertThat(actions).extracting(MessagingConfigurationAction::action)
                .containsExactly(MessagingConfigurationActionType.CREATE, MessagingConfigurationActionType.ACTIVATE, MessagingConfigurationActionType.SAVE_REVISION);
    }

    @Test
    void staleMaintenanceCommandDoesNotCreateARevisionOrAnAction() {
        var created = create(11L, "one:9092");
        var revision = repository.revisions(created.owner(), created.id()).getFirst();
        service.activate(context(11L), created.owner(), created.id(), created.versionNo(), revision.id());

        assertThatThrownBy(() -> service.revise(context(11L), created.owner(), created.id(), created.versionNo(),
                "Stale", kafka("wrong:9092"), CredentialUpdate.keep()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("CONFLICT");
        assertThat(repository.revisions(created.owner(), created.id())).hasSize(1);
        assertThat(actions).hasSize(2);
    }

    @Test
    void authenticatedConnectionsRequireTheManagedCredentialPort() {
        var owner = MetadataOwner.app(11L);
        var context = context(11L);
        var settings = new KafkaConnectionSettings(List.of("secure:9093"), "SASL_SSL", "PLAIN", Duration.ofSeconds(3));
        assertThatThrownBy(() -> service.create(context, owner, "secure", "Secure", settings, CredentialUpdate.bind(41L)))
                .hasMessageContaining("UNAVAILABLE");
        assertThat(repository.findByCode(owner, "secure")).isEmpty();

        var created = service.create(context, owner, "public", "Public", kafka("public:9092"), CredentialUpdate.clear());
        assertThatThrownBy(() -> service.revise(context, owner, created.id(), created.versionNo(),
                "Authenticated", settings, CredentialUpdate.keep())).hasMessageContaining("UNAVAILABLE");
        assertThat(repository.revisions(owner, created.id())).hasSize(1);
    }

    @Test
    void aTrustedAppCannotWriteAnotherAppsConfigurationEvenWithBroadPermissions() {
        assertThatThrownBy(() -> service.create(context(11L), MetadataOwner.app(22L), "forged", "Other App",
                kafka("wrong:9092"), CredentialUpdate.clear())).isInstanceOf(ApplicationException.class)
                .hasMessageContaining("FORBIDDEN");
        assertThat(repository.heads).isEmpty();
        assertThat(actions).isEmpty();
    }

    @Test
    void disablingRetainsTheAcceptedRevisionAndAnIdempotentDisableAddsNoFakeAction() {
        var created = create(11L, "one:9092");
        var revision = repository.revisions(created.owner(), created.id()).getFirst();
        var active = service.activate(context(11L), created.owner(), created.id(), created.versionNo(), revision.id());

        var disabled = service.disable(context(11L), active.owner(), active.id(), active.versionNo());

        assertThat(disabled.status()).isEqualTo(MessagingConfigurationStatus.DISABLED);
        assertThat(disabled.activeRevisionId()).isEqualTo(revision.id());
        assertThat(service.disable(context(11L), disabled.owner(), disabled.id(), disabled.versionNo())).isEqualTo(disabled);
        assertThat(actions).hasSize(3);
        assertThat(actions.getLast().action()).isEqualTo(MessagingConfigurationActionType.DISABLE);
    }

    @Test
    void anActiveReferencePreventsArchivingAndNoReferenceAllowsAnImmutableArchiveAction() {
        var created = create(11L, "one:9092");
        repository.referenced.add(created.id());
        assertThatThrownBy(() -> service.archive(context(11L), created.owner(), created.id(), created.versionNo()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("CONFLICT");
        assertThat(actions).hasSize(1);

        repository.referenced.clear();
        var archived = service.archive(context(11L), created.owner(), created.id(), created.versionNo());
        assertThat(archived.status()).isEqualTo(MessagingConfigurationStatus.ARCHIVED);
        assertThat(actions.getLast().action()).isEqualTo(MessagingConfigurationActionType.ARCHIVE);
        assertThatThrownBy(() -> service.revise(context(11L), archived.owner(), archived.id(), archived.versionNo(),
                "Cannot reopen", kafka("one:9092"), CredentialUpdate.keep())).isInstanceOf(ApplicationException.class);
    }

    private MessagingConnection create(Long app, String endpoint) {
        return service.create(context(app), MetadataOwner.app(app), "events", "Events", kafka(endpoint), CredentialUpdate.clear());
    }
    private static KafkaConnectionSettings kafka(String endpoint) {
        return new KafkaConnectionSettings(List.of(endpoint), "PLAINTEXT", "NONE", Duration.ofSeconds(3));
    }
    static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(app, "app-" + app, "App " + app, 1L),
                new SecurityActor(PrincipalType.SYS_USER, 9001L, "Maintainer", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(SecurityRoles.SUPER_ADMIN), List.of(), "mq-config-test");
    }

    static final class MemoryConnections implements MessagingConnectionRepository {
        private final Map<Long, MessagingConnection> heads = new LinkedHashMap<>();
        private final Map<Long, MessagingConnectionRevision> revisions = new LinkedHashMap<>();
        private final Set<Long> referenced = new java.util.HashSet<>();
        private final Set<Long> activated = new java.util.HashSet<>();
        @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return referenced.contains(id); }
        @Override public Optional<MessagingConnection> find(MetadataOwner owner, Long id) {
            return Optional.ofNullable(heads.get(id)).filter(value -> value.owner().equals(owner));
        }
        @Override public Optional<MessagingConnection> lock(MetadataOwner owner, Long id) { return find(owner, id); }
        @Override public Optional<MessagingConnection> findByCode(MetadataOwner owner, String code) {
            return heads.values().stream().filter(value -> value.owner().equals(owner) && value.code().equals(code)).findFirst();
        }
        @Override public void insert(MessagingConnection value) { heads.put(value.id(), value); if (value.status() == MessagingConfigurationStatus.ACTIVE) activated.add(value.activeRevisionId()); }
        @Override public boolean update(MessagingConnection value, long expected) {
            if (heads.get(value.id()).versionNo() != expected) return false;
            heads.put(value.id(), value); if (value.status() == MessagingConfigurationStatus.ACTIVE) activated.add(value.activeRevisionId()); return true;
        }
        @Override public boolean wasActivated(MetadataOwner owner, Long id, Long revision) { return find(owner, id).isPresent() && findRevision(owner, revision).filter(v -> v.connectionId().equals(id)).isPresent() && activated.contains(revision); }
        @Override public void insertRevision(MessagingConnectionRevision value) { revisions.put(value.id(), value); }
        @Override public Optional<MessagingConnectionRevision> findRevision(MetadataOwner owner, Long id) {
            return Optional.ofNullable(revisions.get(id)).filter(value -> value.owner().equals(owner));
        }
        public List<MessagingConnectionRevision> revisions(MetadataOwner owner, Long connectionId) {
            return revisions.values().stream().filter(value -> value.owner().equals(owner) && value.connectionId().equals(connectionId)).toList();
        }
        @Override public MessagingPage<MessagingConnectionRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) {
            var rows = revisions(owner, id).stream().sorted(java.util.Comparator.comparingLong(MessagingConnectionRevision::revisionNo).reversed()).toList();
            return new MessagingPage<>(rows.stream().skip((long)(pageNo-1)*pageSize).limit(pageSize).toList(), rows.size(), pageNo, pageSize);
        }
        @Override public MessagingPage<MessagingConnection> page(MetadataOwner owner, MessagingConfigurationQuery query) {
            var rows = heads.values().stream().filter(value -> value.owner().equals(owner)).toList();
            return new MessagingPage<>(rows, rows.size(), query.pageNo(), query.pageSize());
        }
    }
}
