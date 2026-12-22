package io.saasforge.retention.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

class RetentionHoldServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void publicHoldMutationsAlwaysRequireTrustedContext() {
        assertThat(Arrays.stream(RetentionHoldService.class.getMethods())
                .filter(method -> method.getDeclaringClass().equals(RetentionHoldService.class))
                .filter(method -> Set.of("create", "release").contains(method.getName())))
                .allSatisfy(method -> assertThat(method.getParameterTypes()[0]).isEqualTo(SecurityContext.class));
    }

    @Test
    void rejectsCustomerActorsAtPlatformTenantBeforeWrites() {
        var repository = new InMemoryRetentionHoldRepository();
        var customer = new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new SecurityActor(PrincipalType.CUSTOMER, 7001L, "Customer", null),
                Set.of(), Set.of("maintenance:data-retention:hold"), List.of(), "hold-test");
        assertThatThrownBy(() -> holdService(repository).create(customer,
                new CreateRetentionHoldCommand(1L, 7L, "messaging-outbox", 91L, "inquiry", null)))
                .isInstanceOf(DataRetentionException.class);
        assertThat(repository.holds).isEmpty();
    }

    @Test
    void requiresCapabilityPermissionBeforeCreatingHold() {
        var repository = new InMemoryRetentionHoldRepository();
        var operator = new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 7001L, "Operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "hold-test");
        assertThatThrownBy(() -> holdService(repository).create(operator,
                new CreateRetentionHoldCommand(1L, 7L, "messaging-outbox", 91L, "inquiry", null)))
                .isInstanceOf(DataRetentionException.class);
        assertThat(repository.holds).isEmpty();
    }

    @Test
    void requiresThePolicyRegistry() {
        assertThatThrownBy(() -> new RetentionHoldService(new InMemoryRetentionHoldRepository(), () -> 1L,
                Clock.fixed(NOW, ZoneOffset.UTC), null, new io.saasforge.retention.support.InMemoryRetentionInfrastructure()))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("policies");
    }

    @Test
    void createsRecordHoldWithGeneratedIdAndTrustedScope() {
        InMemoryRetentionHoldRepository repository = new InMemoryRetentionHoldRepository();
        RetentionHoldService service = holdService(repository);

        RetentionHold created = service.create(operator(7001L), new CreateRetentionHoldCommand(
                1L,
                7L,
                "messaging-outbox",
                91L,
                "regulatory inquiry",
                null
        ));

        assertThat(created.id()).isEqualTo(1001L);
        assertThat(created.appId()).isEqualTo(1L);
        assertThat(created.tenantId()).isEqualTo(7L);
        assertThat(created.status()).isEqualTo(RetentionHoldStatus.ACTIVE);
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.createdBy()).isEqualTo(7001L);
    }

    @Test
    void rejectsOtherAppCreationAndReleaseWithoutChangingHold() {
        var repository = new InMemoryRetentionHoldRepository();
        var service = holdService(repository);
        var created = service.create(operator(7001L), new CreateRetentionHoldCommand(
                1L, 7L, "messaging-outbox", 91L, "inquiry", null));
        var otherApp = new SecurityContext(operator(7002L).tenantContext(),
                new AppContext(2L, "app-two", "App Two", 0L), operator(7002L).actor(),
                Set.of(), Set.of("maintenance:data-retention:hold"), List.of(), "hold-test");
        assertThatThrownBy(() -> service.create(otherApp, new CreateRetentionHoldCommand(
                1L, 7L, "messaging-outbox", 91L, "inquiry", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.release(otherApp, created.id()))
                .isInstanceOf(DataRetentionException.class);
        assertThat(repository.holds.get(created.id()).status()).isEqualTo(RetentionHoldStatus.ACTIVE);
        assertThat(repository.holds).hasSize(1);
    }

    @Test
    void releaseRequiresPermissionBeforeReadingOrWritingHold() {
        var repository = mock(RetentionHoldRepository.class);
        var unauthorized = new SecurityContext(operator(7002L).tenantContext(), operator(7002L).appContext(),
                operator(7002L).actor(), Set.of(), Set.of(), List.of(), "hold-test");
        assertThatThrownBy(() -> holdService(repository).release(unauthorized, 1001L))
                .isInstanceOf(DataRetentionException.class);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void releaseIsIdempotentButMissingHoldIsNotFound() {
        InMemoryRetentionHoldRepository repository = new InMemoryRetentionHoldRepository();
        RetentionHoldService service = holdService(repository);
        RetentionHold created = service.create(operator(7001L), new CreateRetentionHoldCommand(
                1L, 7L, "messaging-outbox", 91L, "regulatory inquiry", null));

        RetentionHold released = service.release(operator(7002L), created.id());
        assertThat(released.status()).isEqualTo(RetentionHoldStatus.RELEASED);
        assertThat(released.createdBy()).isEqualTo(7001L);
        assertThat(released.releasedBy()).isEqualTo(7002L);
        assertThat(service.release(operator(7002L), created.id()).status())
                .isEqualTo(RetentionHoldStatus.RELEASED);
        assertThatThrownBy(() -> service.release(operator(7002L), 999L))
                .isInstanceOf(DataRetentionException.class)
                .extracting(ex -> ((DataRetentionException) ex).errorCode())
                .isEqualTo("DATA_RETENTION_HOLD_NOT_FOUND");
        assertThat(repository.holds.get(created.id())).isEqualTo(released);
        assertThat(released.versionNo()).isEqualTo(1L);
    }

    @Test
    void rejectsExpiredHoldAtCreationTime() {
        RetentionHoldService service = holdService(new InMemoryRetentionHoldRepository());

        assertThatThrownBy(() -> service.create(operator(7001L), new CreateRetentionHoldCommand(
                1L,
                7L,
                "messaging-outbox",
                null,
                "regulatory inquiry",
                NOW
        ))).isInstanceOf(DataRetentionException.class)
                .extracting(ex -> ((DataRetentionException) ex).errorCode())
                .isEqualTo("DATA_RETENTION_HOLD_UNTIL_INVALID");
    }

    @Test
    void cannotCreateAHoldThatWouldExtendFixedAuthenticationSecretDeadlines() {
        var contributor=mock(RetentionCleanupContributor.class,org.mockito.Answers.CALLS_REAL_METHODS);
        when(contributor.targetCode()).thenReturn("fixed-secret-material");
        when(contributor.supportsHolds()).thenReturn(false);
        when(contributor.policy()).thenReturn(new RetentionPolicyView("fixed-secret-material",0,RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,true));
        var repository=new InMemoryRetentionHoldRepository();
        var service=new RetentionHoldService(repository,()->1000L,Clock.fixed(NOW,ZoneOffset.UTC),
                new RetentionPolicyRegistry(List.of(contributor),new DataRetentionProperties()),new io.saasforge.retention.support.InMemoryRetentionInfrastructure());
        assertThatThrownBy(()->service.create(operator(7001L),new CreateRetentionHoldCommand(1L,7L,"fixed-secret-material",91L,"retain facts",null)))
                .isInstanceOf(DataRetentionException.class).extracting(ex->((DataRetentionException)ex).errorCode()).isEqualTo("DATA_RETENTION_HOLD_UNSUPPORTED");
        assertThat(repository.holds).isEmpty();
    }

    private static RetentionHoldService holdService(RetentionHoldRepository repository) {
        AtomicLong sequence = new AtomicLong(1000L);
        return new RetentionHoldService(
                repository,
                sequence::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC),
                policies(), new io.saasforge.retention.support.InMemoryRetentionInfrastructure()
        );
    }

    private static RetentionPolicyRegistry policies() {
        var contributor = mock(RetentionCleanupContributor.class, org.mockito.Answers.CALLS_REAL_METHODS);
        when(contributor.targetCode()).thenReturn("messaging-outbox");
        when(contributor.policy()).thenReturn(new RetentionPolicyView("messaging-outbox", 0,
                RetentionAction.DELETE, Duration.ofDays(30), Duration.ofDays(30), false));
        return new RetentionPolicyRegistry(List.of(contributor), new DataRetentionProperties());
    }

    private static SecurityContext operator(long id) {
        return new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new SecurityActor(PrincipalType.SYS_USER, id, "Operator", "INTERNAL"),
                Set.of(), Set.of("maintenance:data-retention:hold", "maintenance:data-retention:read"),
                List.of(), "hold-test");
    }

    private static final class InMemoryRetentionHoldRepository implements RetentionHoldRepository {

        private final Map<Long, RetentionHold> holds = new LinkedHashMap<>();

        @Override
        public RetentionHold insert(RetentionHold hold) {
            holds.put(hold.id(), hold);
            return hold;
        }

        @Override
        public Optional<RetentionHold> findById(Long appId, Long tenantId, Long holdId) {
            return Optional.ofNullable(holds.get(holdId))
                    .filter(hold -> hold.appId().equals(appId) && hold.tenantId().equals(tenantId));
        }

        @Override
        public Optional<RetentionHold> findById(Long appId, Long holdId) {
            return Optional.ofNullable(holds.get(holdId)).filter(hold -> hold.appId().equals(appId));
        }

        @Override
        public RetentionHoldPage page(RetentionHoldPageQuery query) {
            List<RetentionHold> items = holds.values().stream()
                    .filter(hold -> hold.appId().equals(query.appId()))
                    .filter(hold -> query.tenantId() == null || hold.tenantId().equals(query.tenantId()))
                    .filter(hold -> query.targetCode() == null || hold.targetCode().equals(query.targetCode()))
                    .filter(hold -> query.status() == null || hold.status() == query.status())
                    .toList();
            return new RetentionHoldPage(items, items.size(), query.pageNo(), query.pageSize());
        }

        @Override
        public boolean release(Long appId, Long tenantId, Long holdId, Long releasedBy, Instant releasedAt) {
            RetentionHold existing = holds.get(holdId);
            if (existing == null || !existing.appId().equals(appId) || !existing.tenantId().equals(tenantId)
                    || existing.status() == RetentionHoldStatus.RELEASED) {
                return false;
            }
            holds.put(holdId, existing.release(releasedBy, releasedAt));
            return true;
        }
    }
}
