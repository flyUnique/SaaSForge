package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.iam.application.CreateIamUserCommand;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamUserManagementService;
import io.saasforge.iam.application.ReplaceUserRolesCommand;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/** Genuine source authoring/transport/application; only malicious head SQL is fault-injected in a real native transaction. */
@Testcontainers
class DocumentNativeSelectionActorPostgresTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void anotherAuthorizedActorRestoresBothAppsAndForgedSelectionsCannotBorrowTheNativeTransition() throws Exception {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            var installed = new ArrayList<Installed>();
            for (long sourceApp : List.of(fixture.source.appId, fixture.source.otherAppId)) {
                long targetApp = sourceApp == fixture.source.appId ? fixture.target.appId : fixture.target.otherAppId;
                var source = TwoEnvironmentDocumentNativeAcceptanceTest.createPublishedSource(fixture, sourceApp, targetApp, "Selection actor");
                var identity = new DocumentTemplateIdentity(source.template().templateCode(), source.template().templateVersion());
                var access = fixture.source.access(sourceApp, 1L);
                var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", access.appCode(),
                        null, identity.resourceCode()), source.revision().id(), "document")), "document-selection:" + sourceApp, sourceApp, targetApp);
                var installation = fixture.bindAll(promotion, sourceApp, targetApp);
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                var receipt = fixture.target.apply(installation, "document-selection-apply:" + sourceApp, targetApp);
                var version = receipt.items().getFirst().nativeVersion();
                var candidate = fixture.target.bean(DocumentTemplateInstallationRepository.class)
                        .candidateByRevision(targetApp, version.resourceId(), version.versionId()).orElseThrow();
                installed.add(new Installed(targetApp, identity, candidate, receipt));
            }
            var admin = fixture.target.caller(fixture.target.appId, 1L);
            var other = fixture.target.bean(IamUserManagementService.class).createUser(new CreateIamUserCommand(admin, IamUserType.INTERNAL,
                    "document-selection-admin", null, null, "document-selection-admin-password", "Document selection administrator"));
            var roles = fixture.target.bean(IamAccessRepository.class).findRolesByUserId(1L, admin.actor().actorId())
                    .stream().map(role -> role.roleId()).toList();
            fixture.target.bean(IamAccessManagementService.class).replaceUserRoles(new ReplaceUserRolesCommand(1L, other.userId(), roles));
            for (var selection : installed) exerciseSelection(fixture, selection, other.userId());
        }
    }

    private static void exerciseSelection(TwoEnvironmentMetadataReleaseFixture fixture, Installed selection, Long otherActor) {
        var current = fixture.target.renewCaller(selection.app(), 1L, otherActor);
        assertThat(current.actor().actorId()).isNotEqualTo(selection.candidate().actorId());
        assertThat(current.hasPermission("document:template:manage")).isTrue();
        assertThat(current.hasPermission(io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions.REVERT)).isTrue();
        var owner = new NativeMetadataOwner(MetadataScope.APP, selection.app(), null);
        var service = fixture.target.bean(DocumentTemplateInstallationService.class);
        var prepared = service.describePreparation(current, owner, selection.candidate().reference(), selection.identity());
        fixture.target.bean(io.saasforge.metadatarelease.core.application.MetadataApplicationService.class)
                .previewRevert(fixture.target.access(selection.app(), 1L), selection.receipt().id());
        var restoration = service.describeRestoration(current, prepared);
        var before = service.inspect(current, owner, selection.identity());
        var jdbc = fixture.target.jdbc;
        var originalRow = jdbc.queryForMap("select * from document_template where app_id=? and id=?", selection.app(), before.templateId());
        var origin = jdbc.queryForMap("select * from document_template_installation_candidate where app_id=? and revision_id=?", selection.app(), prepared.revisionId());
        var actions = jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='DOCUMENT_TEMPLATE' and owner_app_id=?", Long.class, selection.app());
        var tx = new TransactionTemplate(fixture.target.bean(PlatformTransactionManager.class));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> writeHead(jdbc, selection.app(), before, null, current.actor().actorId(),
                fixture.target.bean(Clock.class).instant(), null, "", 1)))
                .isInstanceOf(DataIntegrityViolationException.class).rootCause().hasMessageContaining("DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE");

        for (var mutation : List.of("actor", "time", "execution", "business", "creation", "identity", "counter")) {
            var repository = spy(fixture.target.bean(DocumentTemplateInstallationRepository.class));
            doAnswer(call -> {
                var expected = (DocumentTemplateInstallationRepository.State) call.getArgument(1);
                var actor = (MetadataMaintenanceActor) call.getArgument(3);
                var at = (Instant) call.getArgument(4);
                writeHead(jdbc, call.getArgument(0), expected, call.getArgument(2), mutation.equals("actor") ? selection.candidate().actorId() : actor.id(),
                        mutation.equals("time") ? at.plusSeconds(1) : at, mutation.equals("execution") ? "async_job:forged-native-selection" : actor.executionReference(),
                        switch (mutation) {
                            case "business" -> ",template_name='Forged selection content'";
                            case "creation" -> ",created_by_id=" + otherActor;
                            case "identity" -> ",template_code='FORGED_DOCUMENT_IDENTITY'";
                            default -> "";
                        }, mutation.equals("counter") ? 2 : 1);
                return null;
            }).when(repository).selectPublication(any(), any(), any(), any(), any());
            var injected = new DocumentTemplateInstallationService(repository, fixture.target.bean(MetadataOwnerAuthorizationPort.class),
                    fixture.target.bean(NativeInstallationJournal.class), fixture.target.bean(DocumentTemplateContentCodec.class),
                    fixture.target.bean(DocumentInstallationValidator.class), fixture.target.bean(DocumentInstallationPublicationFiles.class), tx,
                    fixture.target.bean(Clock.class), MybatisPlusIdGenerator::nextId);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> injected.restore(current, restoration)))
                    .as("real native transition cannot authorize forged %s", mutation).isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining(switch (mutation) {
                        case "creation" -> "document identity, owner and creation facts are immutable";
                        case "identity" -> "DOCUMENT_TEMPLATE_IDENTITY_IMMUTABLE";
                        case "counter" -> "document mutation requires actual updater and next revision";
                        default -> "DOCUMENT_INSTALLATION_SELECTION_MISMATCH";
                    });
            assertThat(jdbc.queryForMap("select * from document_template where app_id=? and id=?", selection.app(), before.templateId())).isEqualTo(originalRow);
            assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='DOCUMENT_TEMPLATE' and owner_app_id=?", Long.class, selection.app())).isEqualTo(actions);
        }
        assertThat(jdbc.update("""
                update document_template set published_revision_id=null,version_no=version_no+1 where app_id=? and id=? and version_no=?
                """, selection.app(), before.templateId(), before.rowVersionNo() - 1)).isZero();
        long wrongApp = selection.app() == fixture.target.appId ? fixture.target.otherAppId : fixture.target.appId;
        assertThat(jdbc.update("update document_template set published_revision_id=null where app_id=? and id=?", wrongApp, before.templateId())).isZero();

        fixture.target.restore(selection.receipt(), "document-selection-restore:" + selection.app(), selection.app());
        var restored = jdbc.queryForMap("select * from document_template where app_id=? and id=?", selection.app(), before.templateId());
        assertThat(restored).containsEntry("published_revision_id", null).containsEntry("created_by_id", selection.candidate().actorId())
                .containsEntry("updated_by_type", "SYS_USER").containsEntry("updated_by_id", otherActor).containsEntry("updated_execution_reference", null);
        var transition = jdbc.queryForMap("""
                select acted_by,acted_at,before_row_version_no,after_revision_id from document_template_installation_transition
                where app_id=? and candidate_revision_id=? and operation='RESTORE'
                """, selection.app(), prepared.revisionId());
        assertThat(transition).containsEntry("acted_by", otherActor).containsEntry("acted_at", restored.get("updated_at"))
                .containsEntry("before_row_version_no", before.rowVersionNo()).containsEntry("after_revision_id", null);
        assertThat(restored.get("version_no")).isEqualTo(before.rowVersionNo() + 1);
        assertThat(jdbc.queryForMap("select * from document_template_installation_candidate where app_id=? and revision_id=?", selection.app(), prepared.revisionId())).isEqualTo(origin);
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='DOCUMENT_TEMPLATE' and owner_app_id=?", Long.class, selection.app())).isEqualTo(actions + 1);
    }

    private static void writeHead(JdbcTemplate jdbc, Long app, DocumentTemplateInstallationRepository.State expected, Long revision, Long actor,
            Instant at, String execution, String extra, int counterStep) {
        assertThat(jdbc.update("""
                update document_template set published_revision_id=?,version_no=version_no+?,updated_at=?,updated_by_type='SYS_USER',
                    updated_by_id=?,updated_execution_reference=?""" + extra + " where app_id=? and id=? and version_no=? and content_revision_no=? and draft_revision_id is not distinct from ? and published_revision_id is not distinct from ?",
                revision, counterStep, Timestamp.from(at), actor, execution, app, expected.templateId(), expected.rowVersionNo(), expected.revisionNo(),
                expected.draftRevisionId(), expected.publishedRevisionId())).isEqualTo(1);
    }
    private record Installed(long app, DocumentTemplateIdentity identity, DocumentTemplateInstallationRepository.Candidate candidate, Receipt receipt) { }
}
