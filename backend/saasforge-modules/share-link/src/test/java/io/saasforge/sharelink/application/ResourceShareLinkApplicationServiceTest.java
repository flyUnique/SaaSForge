package io.saasforge.sharelink.application;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.sharelink.domain.ResourceShareLink;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ResourceShareLinkApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-31T08:00:00Z");

    private final InMemoryResourceShareLinkRepository repository = new InMemoryResourceShareLinkRepository();
    private final ResourceShareLinkApplicationService service = new ResourceShareLinkApplicationService(
            repository,
            () -> "share-token",
            token -> "a".repeat(64),
            new IncrementingIdSupplier(),
            Clock.fixed(NOW, ZoneId.of("UTC"))
    );

    @Test
    void createPersistsAndResolveReturnsExtensionPayload() {
        Map<String, Object> extensionPayload = Map.of(
                "schemaVersion", 1,
                "reportDefinitionId", "100",
                "reportVersionId", "201",
                "allowedViewType", "WORKBOOK",
                "allowExport", false);

        CreatedResourceShareLink created = service.create(
                context(1L, 10L),
                new CreateResourceShareLinkCommand(
                        "REPORT_SNAPSHOT_VIEW",
                        "REPORT_SNAPSHOT",
                        "401",
                        201L,
                        null,
                        NOW.plusSeconds(3600),
                        extensionPayload));

        assertThat(created.shareLinkId()).isEqualTo(1001L);
        assertThat(created.extensionPayload()).isEqualTo(extensionPayload);
        assertThat(repository.rows).hasSize(1);
        assertThat(repository.rows.getFirst().extensionPayload()).isEqualTo(extensionPayload);

        ResolvedResourceShareLink resolved = service.resolve(
                "share-token",
                "REPORT_SNAPSHOT_VIEW",
                "REPORT_SNAPSHOT");

        assertThat(resolved.shareLinkId()).isEqualTo(1001L);
        assertThat(resolved.extensionPayload()).isEqualTo(extensionPayload);
    }

    @Test
    void pageByResourceIsScopedByCurrentAppTenantAndResourceLocator() {
        repository.rows.add(link(1L, 1L, 10L, "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "401",
                ResourceShareLinkStatus.ACTIVE, NOW.minusSeconds(20)));
        repository.rows.add(link(2L, 1L, 10L, "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "401",
                ResourceShareLinkStatus.REVOKED, NOW.minusSeconds(10)));
        repository.rows.add(link(3L, 1L, 11L, "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "401",
                ResourceShareLinkStatus.ACTIVE, NOW.minusSeconds(5)));
        repository.rows.add(link(4L, 2L, 10L, "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "401",
                ResourceShareLinkStatus.ACTIVE, NOW.minusSeconds(4)));
        repository.rows.add(link(5L, 1L, 10L, "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "402",
                ResourceShareLinkStatus.ACTIVE, NOW.minusSeconds(3)));

        ResourceShareLinkPage page = service.pageByResource(
                context(1L, 10L),
                new ListResourceShareLinksQuery("REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT", "401", 20, 0));

        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.items()).extracting(ResourceShareLinkView::shareLinkId)
                .containsExactly(2L, 1L);
    }

    private static ResourceShareLink link(
            Long id,
            Long appId,
            Long tenantId,
            String scenario,
            String resourceType,
            String resourceCode,
            ResourceShareLinkStatus status,
            Instant createdAt
    ) {
        return new ResourceShareLink(
                id,
                appId,
                "app-" + appId,
                "App " + appId,
                tenantId,
                "tenant-" + tenantId,
                "PLATFORM",
                "Tenant " + tenantId,
                scenario,
                resourceType,
                resourceCode,
                201L,
                null,
                String.valueOf((char) ('a' + id.intValue())).repeat(64),
                status,
                NOW.plusSeconds(3600),
                9001L,
                status == ResourceShareLinkStatus.REVOKED ? 9002L : null,
                createdAt,
                createdAt,
                status == ResourceShareLinkStatus.REVOKED ? NOW.minusSeconds(1) : null,
                0L,
                Map.of("schemaVersion", 1, "shareCode", "RS-" + resourceCode)
        );
    }

    private static SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9001L, "User", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(new SecurityDataScope("share-link", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-share-link",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static final class IncrementingIdSupplier implements java.util.function.LongSupplier {
        private long value = 1000L;

        @Override
        public long getAsLong() {
            value += 1;
            return value;
        }
    }

    private static final class InMemoryResourceShareLinkRepository implements ResourceShareLinkRepository {
        private final List<ResourceShareLink> rows = new ArrayList<>();

        @Override
        public void insert(ResourceShareLink shareLink) {
            rows.add(shareLink);
        }

        @Override
        public Optional<ResourceShareLink> findByTokenHash(String tokenHash) {
            return rows.stream()
                    .filter(row -> row.tokenHash().equals(tokenHash))
                    .findFirst();
        }

        @Override
        public Optional<ResourceShareLink> findById(Long appId, Long tenantId, Long shareLinkId) {
            return rows.stream()
                    .filter(row -> row.appId().equals(appId))
                    .filter(row -> row.tenantId().equals(tenantId))
                    .filter(row -> row.id().equals(shareLinkId))
                    .findFirst();
        }

        @Override
        public List<ResourceShareLink> pageByResource(
                Long appId,
                Long tenantId,
                String scenario,
                String resourceType,
                String resourceCode,
                int limit,
                long offset
        ) {
            return rows.stream()
                    .filter(row -> row.appId().equals(appId))
                    .filter(row -> row.tenantId().equals(tenantId))
                    .filter(row -> row.scenario().equals(scenario))
                    .filter(row -> row.resourceType().equals(resourceType))
                    .filter(row -> row.resourceCode().equals(resourceCode))
                    .sorted(Comparator.comparing(ResourceShareLink::createdAt).reversed())
                    .skip(offset)
                    .limit(limit)
                    .toList();
        }

        @Override
        public long countByResource(
                Long appId,
                Long tenantId,
                String scenario,
                String resourceType,
                String resourceCode
        ) {
            return rows.stream()
                    .filter(row -> row.appId().equals(appId))
                    .filter(row -> row.tenantId().equals(tenantId))
                    .filter(row -> row.scenario().equals(scenario))
                    .filter(row -> row.resourceType().equals(resourceType))
                    .filter(row -> row.resourceCode().equals(resourceCode))
                    .count();
        }

        @Override
        public boolean revoke(
                Long appId,
                Long tenantId,
                Long shareLinkId,
                Long expectedVersionNo,
                Long revokedBy,
                Instant revokedAt
        ) {
            return false;
        }
    }
}
