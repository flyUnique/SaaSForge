package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.DocumentMetadataContributor;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.UpdatePermissionCommand;
import io.saasforge.metadatarelease.core.application.MetadataApplicationDigest;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.core.application.MetadataApplicationRegistry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.PermissionCode;
import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;

/** Actual session revocation and ordinary IAM permission changes during production preparation/apply/revert. */
@Testcontainers
class TwoEnvironmentLiveExecutionFenceAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test void firstProbeRevocationAndFreshApplyRevertPermissionsPreventAllPublicationWrites() throws Exception {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET, List.of(StorageConfiguration.class), Map.of())) {
            var first = TwoEnvironmentDocumentNativeAcceptanceTest.createPublishedSource(fixture, fixture.source.appId, fixture.target.appId, "Revoked preparation");
            var second = TwoEnvironmentDocumentNativeAcceptanceTest.createPublishedSource(fixture, fixture.source.otherAppId, fixture.target.otherAppId, "Live control permission");
            Long firstInstallation = promote(fixture, first);
            Long secondInstallation = promote(fixture, second);
            fixture.target.prepare(secondInstallation, second.targetApp());
            var storage = fixture.target.bean(ObservedStorage.class);
            storage.reads.set(0); storage.writes.set(0);
            storage.beforeRead.set(() -> fixture.target.bean(RefreshSessionService.class).revokeByPrincipal(1L,
                    PrincipalType.SYS_USER, 1L, RefreshClientType.ADMIN_WEB, "native-acceptance-" + first.targetApp(), "revoked-during-probe"));
            assertThatThrownBy(() -> fixture.target.prepare(firstInstallation, first.targetApp())).isInstanceOf(AssertionError.class);
            assertThat(storage.reads).hasValue(1);
            assertThat(storage.writes).hasValue(0);
            assertThat(count(fixture, "document_template_installation_candidate", first.targetApp())).isZero();
            assertThat(count(fixture, "document_template_installation_validation", first.targetApp())).isZero();
            assertThat(count(fixture, "document_template_publication_action", first.targetApp())).isZero();

            var original = fixture.target.access(second.targetApp(), 1L);
            var contributor = spy(fixture.target.bean(DocumentMetadataContributor.class));
            var service = application(fixture.target, contributor);
            var preview = service.previewApply(original, secondInstallation);
            var applyPermissionRemoved = new AtomicBoolean();
            doAnswer(call -> {
                call.callRealMethod();
                if (applyPermissionRemoved.compareAndSet(false, true))
                    renamePermission(fixture.target, MetadataApplicationPermissions.APPLY, "fence:revoked:apply");
                return null;
            }).when(contributor).revalidate(any(), any(), any());
            assertThatThrownBy(() -> service.apply(original, secondInstallation,
                    confirm(preview, "revoked-native-apply")))
                    .hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
            assertThat(count(fixture, "metadata_release_application", second.targetApp())).isZero();
            assertThat(count(fixture, "document_template_publication_action", second.targetApp())).isZero();
            assertThat(fixture.target.jdbc.queryForObject("select count(*) from document_template where app_id=? and published_revision_id is not null", Long.class, second.targetApp())).isZero();
            renamePermission(fixture.target, "fence:revoked:apply", MetadataApplicationPermissions.APPLY);
            reset(contributor);
            var applied = fixture.target.apply(secondInstallation, "allowed-native-apply", second.targetApp());
            var revert = service.previewRevert(original, applied.id());
            var revertPermissionRemoved = new AtomicBoolean();
            doAnswer(call -> {
                call.callRealMethod();
                if (revertPermissionRemoved.compareAndSet(false, true))
                    renamePermission(fixture.target, MetadataApplicationPermissions.REVERT, "fence:revoked:revert");
                return null;
            }).when(contributor).revalidateRevert(any(), any(), any(), any());
            assertThatThrownBy(() -> service.revert(original, applied.id(),
                    confirm(revert, "revoked-native-revert")))
                    .hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
            assertThat(count(fixture, "metadata_release_application", second.targetApp())).isEqualTo(1);
            assertThat(count(fixture, "document_template_publication_action", second.targetApp())).isEqualTo(1);
            assertThat(fixture.target.jdbc.queryForObject("select published_revision_id from document_template where app_id=?", Long.class, second.targetApp()))
                    .isEqualTo(applied.items().getFirst().nativeVersion().versionId());
        }
    }
    private static io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm confirm(
            io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview preview, String key) {
        return new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm(preview.id(), preview.digest(), key,
                "Actual revocation fence acceptance", preview.items().stream().filter(item -> item.action().name().equals("REPLACE"))
                        .map(item -> item.key()).collect(java.util.stream.Collectors.toSet()));
    }
    private static Long promote(TwoEnvironmentMetadataReleaseFixture fixture, TwoEnvironmentDocumentNativeAcceptanceTest.Source source) {
        var access = fixture.source.access(source.sourceApp(), 1L);
        var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", access.appCode(), null,
                new io.saasforge.document.domain.DocumentTemplateIdentity("NATIVE_DOCUMENT", "v1").resourceCode()), source.revision().id(), "document")), "fence-document:" + source.sourceApp(), source.sourceApp(), source.targetApp());
        return fixture.bindAll(promotion, source.sourceApp(), source.targetApp());
    }
    private static long count(TwoEnvironmentMetadataReleaseFixture fixture, String table, long app) {
        return fixture.target.jdbc.queryForObject("select count(*) from " + table + " where app_id=?", Long.class, app);
    }
    private static void renamePermission(TwoEnvironmentMetadataReleaseFixture.Environment target, String before, String after) {
        Long id = target.jdbc.queryForObject("select id from sys_permission where permission_code=?", Long.class, before);
        var identity = PermissionCode.parse(after);
        target.bean(IamAccessManagementService.class).updatePermission(target.caller(target.otherAppId, 1L),
                new UpdatePermissionCommand(1L, target.otherAppId, id, after, null, null,
                        identity.resourceCode(), identity.action(), null, null, null));
    }
    private static MetadataApplicationService application(TwoEnvironmentMetadataReleaseFixture.Environment target, DocumentMetadataContributor contributor) {
        return new MetadataApplicationService(new MetadataApplicationRegistry(List.of(contributor)), target.bean(ReleaseInstallationRepository.class),
                target.bean(InstallationMaterialRepository.class), target.bean(MetadataApplicationRepository.class),
                target.bean(MetadataApplicationRoutePort.class), target.bean(MetadataApplicationUsagePort.class),
                new MetadataApplicationDigest(), target.bean(PlatformTransactionManager.class), target.bean(Clock.class),
                io.saasforge.common.id.MybatisPlusIdGenerator::nextId, target.bean(LiveReleaseAuthorizationPort.class));
    }
    @TestConfiguration(proxyBeanMethods = false) static class StorageConfiguration {
        @Bean @Primary ObservedStorage observedStorage() { return new ObservedStorage(); }
    }
    static final class ObservedStorage implements ObjectStoragePort {
        private final TwoEnvironmentMetadataReleaseFixture.ByteStorage delegate = new TwoEnvironmentMetadataReleaseFixture.ByteStorage();
        final AtomicReference<Runnable> beforeRead = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger writes = new AtomicInteger();
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) { return delegate.createPresignedUpload(request); }
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) { return delegate.createPresignedAccess(request); }
        public void putObject(PutObjectRequest request) { writes.incrementAndGet(); delegate.putObject(request); }
        public GetObjectResponse getObject(String key) { return delegate.getObject(key); }
        public GetObjectResponse getObjectBounded(String key, int maxBytes) { return delegate.getObjectBounded(key, maxBytes); }
        public InputStream openObjectBounded(String key, int maxBytes) {
            reads.incrementAndGet(); var action = beforeRead.getAndSet(null); if (action != null) action.run();
            return delegate.openObjectBounded(key, maxBytes);
        }
        public ObjectMetadata getObjectMetadata(String key) { return delegate.getObjectMetadata(key); }
        public void deleteObject(String key) { delegate.deleteObject(key); }
    }
}
