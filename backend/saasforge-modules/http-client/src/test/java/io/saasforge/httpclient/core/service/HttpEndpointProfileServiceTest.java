package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePage;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import org.junit.jupiter.api.Test;

import java.net.URI;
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
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpEndpointProfileServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T06:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsProfileWithinAppTenantBoundaryAndRejectsDuplicateCode() {
        InMemoryHttpProfileRepository repository = new InMemoryHttpProfileRepository();
        HttpEndpointProfileService service = service(repository);

        HttpEndpointProfile profile = service.create(context(1L, 2L, 7L), new CreateHttpEndpointProfileCommand(
                1L,
                2L,
                "crm-callback",
                "CRM callback",
                URI.create("https://example.com"),
                List.of("/scheduled/*"),
                Set.of("post"),
                Set.of("X-Request-Id"),
                false,
                HttpAuthType.BEARER,
                new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(16L, null, null),
                Duration.ofSeconds(20), 7L
        ));

        assertThat(profile.id()).isEqualTo(101L);
        assertThat(profile.appId()).isEqualTo(1L);
        assertThat(profile.tenantId()).isEqualTo(2L);
        assertThat(profile.profileCode()).isEqualTo("crm-callback");
        assertThat(profile.allowedMethods()).containsExactly("POST");
        assertThat(profile.allowedHeaderNames()).containsExactly("X-REQUEST-ID");
        assertThat(profile.status()).isEqualTo(HttpEndpointProfileStatus.ACTIVE);
        assertThat(profile.createdAt()).isEqualTo(CLOCK.instant());

        assertThatThrownBy(() -> service.create(context(1L, 2L, 7L), new CreateHttpEndpointProfileCommand(
                1L,
                2L,
                "crm-callback",
                "Duplicate",
                URI.create("https://example.com"),
                List.of("/scheduled/*"),
                Set.of("POST"),
                Set.of(),
                false,
                HttpAuthType.NONE,
                null,
                Duration.ofSeconds(10), 7L
        ))).isInstanceOf(HttpProfileConflictException.class)
                .satisfies(ex -> assertThat(((HttpProfileConflictException) ex).errorCode())
                        .isEqualTo("HTTP_PROFILE_CODE_EXISTS"));
    }

    @Test
    void updatesAndDisablesProfileWithOptimisticVersioning() {
        InMemoryHttpProfileRepository repository = new InMemoryHttpProfileRepository();
        HttpEndpointProfileService service = service(repository);
        repository.insert(profile(101L, 1L, 2L, "crm-callback", 0));

        HttpEndpointProfile updated = service.update(context(1L, 2L, 8L), new UpdateHttpEndpointProfileCommand(
                1L,
                2L,
                101L,
                "CRM callback v2",
                URI.create("https://api.example.com"),
                List.of("/v2/jobs/*"),
                Set.of("POST", "PATCH"),
                Set.of("X-Request-Id"),
                false,
                HttpAuthType.API_KEY,
                new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(17L, null, null),
                Duration.ofSeconds(30), 0L, 8L
        ));

        assertThat(updated.profileCode()).isEqualTo("crm-callback");
        assertThat(updated.profileName()).isEqualTo("CRM callback v2");
        assertThat(updated.baseUrl()).isEqualTo(URI.create("https://api.example.com"));
        assertThat(updated.allowedPathPatterns()).containsExactly("/v2/jobs/*");
        assertThat(updated.allowedMethods()).containsExactlyInAnyOrder("PATCH", "POST");
        assertThat(updated.authType()).isEqualTo(HttpAuthType.API_KEY);
        assertThat(updated.authentication()).isEqualTo(new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(17L, null, null));
        assertThat(updated.versionNo()).isEqualTo(1);
        assertThat(updated.updatedAt()).isEqualTo(CLOCK.instant());

        HttpEndpointProfile disabled = service.disable(context(1L, 2L, 9L), 1L, 2L, 101L, 1L, 9L);

        assertThat(disabled.status()).isEqualTo(HttpEndpointProfileStatus.DISABLED);
        assertThat(disabled.versionNo()).isEqualTo(2);
        assertThat(service.listActive(1L, 2L)).isEmpty();
    }

    @Test
    void requiresTrustedMaintainer() {
        var service = service(new InMemoryHttpProfileRepository());
        assertThatThrownBy(() -> service.create(context(1L, 2L, 7L), new CreateHttpEndpointProfileCommand(1L, 2L, "a", "A", URI.create("https://example.com"), List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.NONE, null, Duration.ofSeconds(10), null))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsStaleVersionAndPreservesHistoricalCreatorOnUpdate() {
        var repository = new InMemoryHttpProfileRepository();
        var service = service(repository);
        repository.insert(profile(101L, 1L, 2L, "crm-callback", 3));
        assertThatThrownBy(() -> service.disable(context(1L, 2L, 9L), 1L, 2L, 101L, 2L, 9L)).isInstanceOf(HttpProfileConflictException.class);
        var updated = service.disable(context(1L, 2L, 9L), 1L, 2L, 101L, 3L, 9L);
        assertThat(updated.createdBy()).isNull();
        assertThat(updated.updatedBy()).isEqualTo(9L);
    }

    @Test
    void isolatesAppsAndTenants() {
        var repository = new InMemoryHttpProfileRepository();
        repository.insert(profile(101L, 1L, 2L, "same", 0));
        repository.insert(profile(102L, 2L, 2L, "same", 0));
        repository.insert(profile(103L, 1L, 3L, "same", 0));
        assertThat(repository.findByCode(1L, 2L, "same").orElseThrow().id()).isEqualTo(101L);
        assertThat(repository.findByCode(2L, 2L, "same").orElseThrow().id()).isEqualTo(102L);
        assertThat(repository.findById(1L, 3L, 101L)).isEmpty();
        assertThat(repository.findById(2L, 2L, 101L)).isEmpty();
    }

    @Test
    void anUnauthorizedCredentialReferenceCannotChangeTheProfile() {
        var repository = new InMemoryHttpProfileRepository();
        repository.insert(profile(101L, 1L, 2L, "same", 0));
        var policy = new io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort() {
            @Override public void lockCredentialOwners(io.saasforge.security.SecurityContext context,
                    io.saasforge.httpclient.core.model.HttpAuthenticationBinding previous,
                    io.saasforge.httpclient.core.model.HttpAuthenticationBinding requested) { }
            @Override public void validateBindings(io.saasforge.security.SecurityContext context, Long profileId,
                    URI baseUrl, HttpAuthType type, io.saasforge.httpclient.core.model.HttpAuthenticationBinding binding) {
                throw new IllegalStateException("CREDENTIAL_REFERENCE_DENIED");
            }
        };
        var service = new HttpEndpointProfileService(repository, new AtomicLong(100)::incrementAndGet, CLOCK, policy);
        assertThatThrownBy(() -> service.update(context(1L, 2L, 7L), new UpdateHttpEndpointProfileCommand(1L, 2L,
                101L, "Changed", URI.create("https://example.com"), List.of("/*"), Set.of("POST"), Set.of(), false,
                HttpAuthType.API_KEY, new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(99L, null, null),
                Duration.ofSeconds(10), 0L, 7L))).hasMessage("CREDENTIAL_REFERENCE_DENIED");
        assertThat(repository.findById(1L, 2L, 101L).orElseThrow().versionNo()).isZero();
        assertThat(repository.findById(1L, 2L, 101L).orElseThrow().authType()).isEqualTo(HttpAuthType.NONE);
    }

    @Test
    void authenticatedUsersStillNeedTheProfileWriteGrant() {
        var allowed = context(1L,2L,7L);
        var readOnly = new io.saasforge.security.SecurityContext(allowed.tenantContext(),allowed.appContext(),allowed.actor(),
                Set.of(),Set.of("http-client:profile:read"),List.of(),"trace").withSessionId(10L);
        assertThatThrownBy(() -> service(new InMemoryHttpProfileRepository()).create(readOnly,new CreateHttpEndpointProfileCommand(
                1L,2L,"test","Test",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,
                HttpAuthType.NONE,null,Duration.ofSeconds(10),7L))).hasMessageContaining("HTTP_PROFILE_PERMISSION_DENIED");
    }

    @Test
    void rejectsForgedMaintainerAndMismatchedAppContext() {
        var service = service(new InMemoryHttpProfileRepository());
        var command = new CreateHttpEndpointProfileCommand(1L, 2L, "a", "A", URI.create("https://example.com"), List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.NONE, null, Duration.ofSeconds(10), 7L);
        assertThatThrownBy(() -> service.create(context(1L, 2L, 8L), command)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> service.create(context(2L, 2L, 7L), command)).isInstanceOf(io.saasforge.error.ApplicationException.class);
    }

    @Test
    void privateNetworkRequiresPermissionAtEveryMutationBoundary() {
        var repository=new InMemoryHttpProfileRepository();
        var service=service(repository);
        var unprivileged=context(1L,2L,7L);
        var create=new CreateHttpEndpointProfileCommand(1L,2L,"private","Private",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),true,HttpAuthType.NONE,null,Duration.ofSeconds(10),7L);
        assertThatThrownBy(()->service.create(unprivileged,create)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        var privileged=new io.saasforge.security.SecurityContext(unprivileged.tenantContext(),unprivileged.appContext(),unprivileged.actor(),Set.of(),Set.of("http-client:profile:write","http-client:profile:private-network"),List.of(),"http-test").withSessionId(10L);
        var profile=service.create(privileged,create);
        service.disable(unprivileged,1L,2L,profile.id(),0L,7L);
        assertThatThrownBy(()->service.activate(unprivileged,1L,2L,profile.id(),1L,7L)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(()->service.update(unprivileged,new UpdateHttpEndpointProfileCommand(1L,2L,profile.id(),"Private update",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),true,HttpAuthType.NONE,null,Duration.ofSeconds(10),1L,7L))).isInstanceOf(io.saasforge.error.ApplicationException.class);
    }

    private static io.saasforge.security.SecurityContext context(Long app, Long tenant, Long actor) {
        return new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(tenant,"tenant","ORGANIZATION","Tenant",tenant),
                new io.saasforge.security.AppContext(app,"app","App",0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,actor,"Maintainer","INTERNAL"),
                Set.of(),Set.of("http-client:profile:write"),List.of(),"http-test").withSessionId(10L);
    }

    private static HttpEndpointProfileService service(InMemoryHttpProfileRepository repository) {
        return new HttpEndpointProfileService(repository, new AtomicLong(100)::incrementAndGet, CLOCK,
                org.mockito.Mockito.mock(io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort.class));
    }

    private static HttpEndpointProfile profile(
            Long id,
            Long appId,
            Long tenantId,
            String profileCode,
            long versionNo
    ) {
        return HttpEndpointProfile.rehydrate(
                id,
                appId,
                tenantId,
                profileCode,
                "CRM callback",
                URI.create("https://example.com"),
                List.of("/scheduled/*"),
                Set.of("POST"),
                Set.of("X-Request-Id"),
                false,
                HttpAuthType.NONE,
                null,
                Duration.ofSeconds(15),
                HttpEndpointProfileStatus.ACTIVE,
                CLOCK.instant().minusSeconds(60),
                CLOCK.instant().minusSeconds(60),
                versionNo, null, null
        );
    }

    private static final class InMemoryHttpProfileRepository implements HttpEndpointProfileRepository {

        private final Map<Long, HttpEndpointProfile> profiles = new LinkedHashMap<>();

        @Override
        public void insert(HttpEndpointProfile profile) {
            profiles.put(profile.id(), copy(profile));
        }

        @Override
        public boolean updateIfVersionMatches(HttpEndpointProfile profile, long expectedVersionNo) {
            HttpEndpointProfile existing = profiles.get(profile.id());
            if (existing == null || existing.versionNo() != expectedVersionNo) {
                return false;
            }
            profiles.put(profile.id(), copy(profile));
            return true;
        }

        @Override
        public Optional<HttpEndpointProfile> findById(Long appId, Long tenantId, Long profileId) {
            return Optional.ofNullable(profiles.get(profileId))
                    .filter(profile -> profile.appId().equals(appId))
                    .filter(profile -> profile.tenantId().equals(tenantId))
                    .map(this::copy);
        }

        @Override
        public Optional<HttpEndpointProfile> findByIdForUpdate(Long appId, Long tenantId, Long profileId) {
            return findById(appId, tenantId, profileId);
        }

        @Override
        public Optional<HttpEndpointProfile> findByCode(Long appId, Long tenantId, String profileCode) {
            return profiles.values().stream()
                    .filter(profile -> profile.appId().equals(appId))
                    .filter(profile -> profile.tenantId().equals(tenantId))
                    .filter(profile -> profile.profileCode().equals(profileCode))
                    .findFirst()
                    .map(this::copy);
        }

        @Override
        public List<HttpEndpointProfile> findActive(Long appId, Long tenantId) {
            return profiles.values().stream()
                    .filter(profile -> profile.appId().equals(appId))
                    .filter(profile -> profile.tenantId().equals(tenantId))
                    .filter(profile -> profile.status() == HttpEndpointProfileStatus.ACTIVE)
                    .sorted(Comparator.comparing(HttpEndpointProfile::id))
                    .map(this::copy)
                    .toList();
        }

        @Override
        public HttpEndpointProfilePage page(HttpEndpointProfilePageQuery query) {
            List<HttpEndpointProfile> items = profiles.values().stream()
                    .filter(profile -> profile.appId().equals(query.appId()))
                    .filter(profile -> profile.tenantId().equals(query.tenantId()))
                    .filter(profile -> query.status() == null || profile.status() == query.status())
                    .sorted(Comparator.comparing(HttpEndpointProfile::id))
                    .map(this::copy)
                    .toList();
            return new HttpEndpointProfilePage(
                    new ArrayList<>(items),
                    items.size(),
                    query.pageNo(),
                    query.pageSize()
            );
        }

        private HttpEndpointProfile copy(HttpEndpointProfile profile) {
            return HttpEndpointProfile.rehydrate(
                    profile.id(),
                    profile.appId(),
                    profile.tenantId(),
                    profile.profileCode(),
                    profile.profileName(),
                    profile.baseUrl(),
                    profile.allowedPathPatterns(),
                    profile.allowedMethods(),
                    profile.allowedHeaderNames(),
                    profile.allowPrivateNetwork(),
                    profile.authType(),
                    profile.authentication(),
                    profile.timeout(),
                    profile.status(),
                    profile.createdAt(),
                    profile.updatedAt(),
                    profile.versionNo(), profile.createdBy(), profile.updatedBy()
            );
        }
    }
}
