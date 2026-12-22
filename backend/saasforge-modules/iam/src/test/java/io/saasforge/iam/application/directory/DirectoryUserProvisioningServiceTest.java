package io.saasforge.iam.application.directory;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserSearchPage;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class DirectoryUserProvisioningServiceTest {
    private static final DirectorySourceKey KEY = new DirectorySourceKey("employees", "company-a");
    private static final Instant NOW = Instant.parse("2026-10-14T00:00:00Z");
    private final Users users = new Users();
    private final Identities identities = new Identities();
    private final AtomicLong ids = new AtomicLong(1000);
    private final DirectorySyncExecution execution = new DirectorySyncExecution(101L, 201L, 1,
            new AppContext(1L, "admin-a", "Admin A", 0L), 1L, 1L);
    private final DirectoryUserProvisioningService service = new DirectoryUserProvisioningService(
            users, identities, (event, context) -> { }, ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void provisionsGlobalUserWithoutPasswordOrTenantGrantAndKeepsNoopVersion() {
        assertThatCode(() -> service.importUser(KEY, snapshot(false, "test-mobile"), execution)).doesNotThrowAnyException();
        var first = service.importUser(KEY, snapshot(false, "test-mobile"), execution);
        var user = users.findById(first.identity().userId()).orElseThrow();
        assertThat(user.userId()).isPositive();
        assertThat(user.passwordHash()).isNull();
        assertThat(user.username()).startsWith("directory-").hasSize(74);
        assertThat(user.versionNo()).isZero();
        assertThat(first.identity().externalUuid()).isEqualTo("-101");
        assertThat(users.values).hasSize(1);
        assertThat(user.createdBy().id()).isNull();
        assertThat(user.createdBy().executionReference()).isEqualTo("async-job:201:attempt:1");
    }

    @Test
    void clearsSourceContactsAndNeverReactivatesDisabledLocalUser() {
        var first = service.importUser(KEY, snapshot(false, "test-mobile"), execution);
        var original = users.findById(first.identity().userId()).orElseThrow();
        service.importUser(KEY, snapshot(false, null), execution);
        var cleared = users.findById(original.userId()).orElseThrow();
        assertThat(cleared.mobile()).isNull();
        assertThat(cleared.versionNo()).isEqualTo(1L);
        users.update(cleared.withStatus(IamUserStatus.DISABLED, execution.actor(), NOW), 1L);
        service.importUser(KEY, snapshot(false, "new-mobile"), execution);
        assertThat(users.findById(original.userId()).orElseThrow().status()).isEqualTo(IamUserStatus.DISABLED);
    }

    @Test
    void recordsConflictWithoutRebindingOrCreatingAnOrphanUser() {
        var existing = service.importUser(KEY, snapshot(false, "same-mobile"), execution).identity();
        var another = new DirectoryUserSnapshot("-102", "ding-b", "union-b", "Another employee", "same-mobile", null, null, false);
        var result = service.importUser(KEY, another, execution);
        assertThat(result.outcome().name()).isEqualTo("CONFLICT");
        assertThat(result.identity().userId()).isNull();
        assertThat(users.values).hasSize(1);
        assertThat(identities.findByKey(1L, KEY, "-101")).contains(existing);
    }

    private static DirectoryUserSnapshot snapshot(boolean fired, String mobile) {
        return new DirectoryUserSnapshot("-101", "ding-a", "union-a", "Fixture employee", mobile, null, null, fired);
    }

    private static final class Users implements IamUserRepository {
        final Map<Long, IamUser> values = new HashMap<>();
        public void insert(IamUser user) { values.put(user.userId(), user); }
        public boolean update(IamUser user, long version) {
            if (values.get(user.userId()).versionNo() != version) { return false; }
            values.put(user.userId(), user); return true;
        }
        public Optional<IamUser> findById(Long id) { return Optional.ofNullable(values.get(id)); }
        public Optional<IamUser> findByAccount(String account) {
            return account == null ? Optional.empty() : values.values().stream().filter(u ->
                    account.equals(u.username()) || account.equals(u.mobile()) || account.equals(u.email())).findFirst();
        }
        public IamUserSearchPage pageActive(String keyword, long offset, int limit) { return new IamUserSearchPage(List.of(), 0); }
    }

    private static final class Identities implements ExternalIdentityRepository {
        public io.saasforge.iam.core.directory.DirectoryResultPage<IamExternalIdentity> pageBySource(
                Long tenantId, DirectorySourceKey key, String keyword, long offset, int limit) {
            return new io.saasforge.iam.core.directory.DirectoryResultPage<>(List.of(), 0);
        }
        final Map<Long, IamExternalIdentity> values = new HashMap<>();
        public void insert(IamExternalIdentity identity) { values.put(identity.identityId(), identity); }
        public boolean update(IamExternalIdentity identity, long version) {
            if (values.get(identity.identityId()).versionNo() != version) { return false; }
            values.put(identity.identityId(), identity); return true;
        }
        public Optional<IamExternalIdentity> findByKey(Long tenantId, DirectorySourceKey key, String uuid) {
            return values.values().stream().filter(i -> i.sourceKey().equals(key) && i.externalUuid().equals(uuid)).findFirst();
        }
        public Optional<IamExternalIdentity> findByIdForUpdate(Long tenantId, Long id) { return findById(tenantId, id); }
        public Optional<IamExternalIdentity> findById(Long tenantId, Long id) { return Optional.ofNullable(values.get(id)); }
    }
}
