package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReleaseResourceCatalogServiceTest {
    @ParameterizedTest
    @CsvSource({"REPORT_VERSION,ARCHIVED,true", "AGENT_CAPABILITY,RETIRED,true", "AGENT_SKILL_RELEASE,RETIRED,true",
            "AI_PROMPT,RETIRED,true", "MESSAGE_TEMPLATE,ARCHIVED,true", "REPORT_VERSION,DRAFT,false", "REPORT_VERSION,SEALED,false"})
    void historicalPublishedVersionsRemainExportableAndDraftsStayUnavailable(String type, String lifecycle, boolean exportable) {
        var promotion = mock(ReleasePromotionService.class);
        var registry = mock(MetadataResourceRegistry.class);
        var histories = mock(MetadataRevisionReader.class);
        var directory = mock(ReleaseResourceCatalogService.Directory.class);
        var context = new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(1L, "catalog-app", "Catalog", 0L), new SecurityActor(PrincipalType.SYS_USER, 31L, "Reader", "INTERNAL"),
                Set.of("SUPER_ADMIN"), Set.of("metadata-release:bundle:read"), List.of(), "catalog-test").withSessionId(77L);
        var access = new ReleaseAccess(1L, "catalog-app", 1L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
        when(promotion.resourceTypes(access)).thenReturn(List.of(new MetadataTypeDescriptor(type, "NATIVE", Set.of("APP"), 1, "1",
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED)));
        when(directory.probeKey(type, MetadataScope.APP)).thenReturn("code");
        when(directory.find(access, type, MetadataScope.APP, "code")).thenReturn(new ReleaseResourceCatalogService.NativeResource("31", "code", "Resource", "native-code"));
        when(registry.nativeProvider("NATIVE")).thenReturn(Optional.empty());
        when(registry.policy("NATIVE")).thenReturn(mock(io.saasforge.metadatachange.port.MetadataResourceAccessPolicy.class));
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "NATIVE", "native-code");
        var revision = new MetadataRevision(9007199254740993L, identity, 1, null, MetadataOperation.CREATE, null, null,
                31L, 1L, 1L, Instant.EPOCH, lifecycle, false, "revision", null);
        when(histories.get(eq(context), any(), eq(revision.id()))).thenReturn(revision);
        var result = new ReleaseResourceCatalogService(promotion, registry, histories, directory)
                .exactVersion(access, type, MetadataScope.APP, "code", revision.id());
        assertThat(result.id()).isEqualTo("9007199254740993");
        assertThat(result.exportable()).isEqualTo(exportable);
    }
}
