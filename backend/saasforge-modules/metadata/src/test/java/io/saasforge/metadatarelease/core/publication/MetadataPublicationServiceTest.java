package io.saasforge.metadatarelease.core.publication;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataPublicationServiceTest {
    private final MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 12L, "TEST_CONFIG", "alpha");
    private final MetadataRevisionReader reader = mock(MetadataRevisionReader.class);
    private final SecurityContext context = context(12L, 9L);
    private String lifecycle = "DRAFT";
    private int writes;
    private final MetadataPublicationProvider provider = new MetadataPublicationProvider() {
        @Override public String resourceType() { return "TEST_CONFIG"; }
        @Override public List<Capability> actions(SecurityContext c, MetadataRevision revision) {
            return List.of(new Capability(Action.PUBLISH, "发布", "DRAFT".equals(lifecycle),
                    "DRAFT".equals(lifecycle) ? null : "版本已经发布"));
        }
        @Override public Long execute(SecurityContext c, MetadataRevision expected, Action action, String reason) {
            assertThat(c).isSameAs(context);
            assertThat(expected.contentRevision()).isEqualTo("draft:1");
            assertThat(reason).isEqualTo("validated configuration");
            lifecycle = "PUBLISHED";
            writes++;
            return expected.id();
        }
    };

    @Test void executesNativePublicationAndReturnsFreshVersionState() {
        when(reader.get(context, identity, 81L)).thenAnswer(invocation -> revision(identity, lifecycle.equals("DRAFT") ? "draft:1" : "published:2"));
        var result = service().execute(context, identity, 81L, Action.PUBLISH, "draft:1", " validated configuration ");
        assertThat(result.contentRevision()).isEqualTo("published:2");
        assertThat(result.actions().getFirst().available()).isFalse();
        assertThat(writes).isEqualTo(1);
    }

    @Test void staleContentCannotBePublished() {
        when(reader.get(context, identity, 81L)).thenReturn(revision(identity, "draft:2"));
        assertThatThrownBy(() -> service().execute(context, identity, 81L, Action.PUBLISH, "draft:1", "reason"))
                .hasMessageContaining("已变化");
        assertThat(writes).isZero();
    }

    @Test void approvalAndPublicationAreDistinctActions() {
        when(reader.get(context, identity, 81L)).thenReturn(revision(identity, "draft:1"));
        assertThatThrownBy(() -> service().execute(context, identity, 81L, Action.APPROVE, "draft:1", "reason"))
                .hasMessageContaining("不支持");
        assertThat(writes).isZero();
    }

    @Test void rejectsCrossAppAndTenantAndForeignRevisionBeforeMutation() {
        assertThatThrownBy(() -> service().state(context(13L, 9L), identity, 81L)).hasMessageContaining("denied");
        var tenant = new MetadataIdentity(MetadataScope.TENANT, 12L, 10L, "TEST_CONFIG", "alpha");
        assertThatThrownBy(() -> service().state(context, tenant, 81L)).hasMessageContaining("denied");
        when(reader.get(context, identity, 81L)).thenReturn(revision(new MetadataIdentity(MetadataScope.APP, 13L, "TEST_CONFIG", "alpha"), "draft:1"));
        assertThatThrownBy(() -> service().state(context, identity, 81L)).hasMessageContaining("归属");
        assertThat(writes).isZero();
    }

    @Test void rejectsDuplicateOrUnregisteredProviders() {
        assertThatThrownBy(() -> new MetadataPublicationService(reader, List.of(provider, provider)))
                .hasMessageContaining("Duplicate");
        var missing = new MetadataIdentity(MetadataScope.APP, 12L, "UNKNOWN", "alpha");
        assertThatThrownBy(() -> service().state(context, missing, 81L)).hasMessageContaining("未配置");
    }









    @Test void nativeSuccessIsExplicitWhenTheResponseStateCannotBeRead() {
        when(reader.get(context, identity, 81L)).thenReturn(revision(identity, "draft:1")).thenThrow(new IllegalStateException("state unavailable"));
        assertThatThrownBy(() -> service().execute(context, identity, 81L, Action.PUBLISH, "draft:1", "validated configuration"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("METADATA_PUBLICATION_RESULT_STATE_UNAVAILABLE");
                    assertThat(error.details()).containsEntry("nativeCallSucceeded", true).containsEntry("actionMayHaveCommitted", true).containsEntry("resultRevisionId", 81L);
                    assertThat(error.details().get("operationId")).isNotNull();
                });
        assertThat(writes).isEqualTo(1);
    }



    @Test void nativeFailureIsReturnedWithoutAnySecondaryPersistence() {
        when(reader.get(context, identity, 81L)).thenReturn(revision(identity, "draft:1"));
        var nativeFailure = new IllegalStateException("native failure");
        var failing = mock(MetadataPublicationProvider.class);
        when(failing.resourceType()).thenReturn("TEST_CONFIG");
        when(failing.actions(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(new Capability(Action.PUBLISH, "发布", true, null)));
        when(failing.execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(nativeFailure);
        assertThatThrownBy(() -> new MetadataPublicationService(reader, List.of(failing))
                .execute(context, identity, 81L, Action.PUBLISH, "draft:1", "validated configuration"))
                .isSameAs(nativeFailure).satisfies(error -> assertThat(error.getSuppressed()).isEmpty());
    }

    private MetadataPublicationService service() { return new MetadataPublicationService(reader, List.of(provider)); }
    private MetadataRevision revision(MetadataIdentity target, String revision) {
        return new MetadataRevision(81L, target, 1, null, null, null, null, 42L, 12L, 9L,
                Instant.parse("2026-10-02T00:00:00Z"), lifecycle, false, revision, null);
    }
    private static SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "t", "INTERNAL", "Tenant", 1),
                new AppContext(appId, "app", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Publisher", "INTERNAL"),
                Set.of(), Set.of("config:publish"), List.of(), "test");
    }
}
