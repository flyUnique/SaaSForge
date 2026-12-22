package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual persisted receipts and owning action facts, verified outside the application transaction. */
final class NativeApplicationReceiptAssertions {
    private static final Set<String> JOURNALED = Set.of("AI_PROMPT", "AGENT_CAPABILITY", "AGENT_SKILL_RELEASE",
            "AGENT_RELEASE", "AGENT_POLICY", "WORKFLOW_TEMPLATE", "DOCUMENT_TEMPLATE", "CONTRACT_TEMPLATE",
            "FILE_PARSE_PROFILE", "IAM_INITIALIZATION_TEMPLATE", "SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE");
    private static final Map<String, String> BI_KINDS = Map.of("BI_DATASET_VERSION", "DATASET", "BI_DIMENSION", "DIMENSION",
            "BI_METRIC_VERSION", "METRIC", "BI_CHART", "CHART", "BI_DASHBOARD", "DASHBOARD");
    private static final Map<String, String> EXCHANGE_KINDS = Map.of("EXCHANGE_DATA_SOURCE", "DATA_SOURCE",
            "EXCHANGE_QUERY_VERSION", "QUERY", "EXCHANGE_TEMPLATE", "TEMPLATE");

    private NativeApplicationReceiptAssertions() { }

    static void assertReceipt(TwoEnvironmentMetadataReleaseFixture.Environment environment, ReleaseAccess access, Receipt receipt) {
        // Rejection probes use separate autocommit statements. A failed PostgreSQL statement cannot poison a native transaction.
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        String permission = receipt.operation() == Operation.APPLY ? MetadataApplicationPermissions.APPLY : MetadataApplicationPermissions.REVERT;
        environment.bean(LiveReleaseAuthorizationPort.class).requireCurrent(access, permission);
        assertThat(access.actor().type()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(access.actor().executionReference()).isNull();
        assertThat(access.securityContext().authMethod()).isEqualTo(AuthenticationMethod.BEARER);
        var session = environment.bean(RefreshSessionService.class).requireActiveSession(access.securityContext().sessionId());
        assertThat(session.id()).isEqualTo(access.securityContext().sessionId());
        assertThat(session.principalType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(session.principalId()).isEqualTo(access.actor().id());
        assertThat(session.appId()).isEqualTo(access.appId());
        assertThat(session.tenantId()).isEqualTo(access.operationTenantId());
        assertThat(receipt.appliedBy()).isEqualTo(access.actor().id());

        var jdbc = environment.jdbc;
        var repository = environment.bean(MetadataApplicationRepository.class);
        var stored = repository.findReceipt(access, receipt.id()).orElseThrow();
        assertThat(stored.receipt()).isEqualTo(receipt);
        assertThat(stored.actorId()).isEqualTo(access.actor().id());
        var row = jdbc.queryForMap("select * from metadata_release_application where app_id=? and id=?", access.appId(), receipt.id());
        assertThat(row).containsEntry("schema_version", 2).containsEntry("app_id", access.appId())
                .containsEntry("operation_tenant_id", access.operationTenantId()).containsEntry("installation_id", receipt.installationId())
                .containsEntry("preview_id", stored.previewId()).containsEntry("operation", receipt.operation().name())
                .containsEntry("reverts_application_id", receipt.revertsApplicationId()).containsEntry("request_digest", receipt.requestDigest())
                .containsEntry("applied_by_type", "SYS_USER").containsEntry("applied_by_id", access.actor().id())
                .containsEntry("reason", receipt.reason()).containsEntry("idempotency_key", stored.idempotencyKey());
        var preview = jdbc.queryForMap("select * from metadata_release_application_preview where app_id=? and id=?", access.appId(), stored.previewId());
        assertThat(preview).containsEntry("schema_version", 2).containsEntry("operation_tenant_id", access.operationTenantId())
                .containsEntry("installation_id", receipt.installationId()).containsEntry("operation", receipt.operation().name())
                .containsEntry("requested_by_type", "SYS_USER").containsEntry("requested_by_id", access.actor().id());
        var json = environment.bean(ObjectMapper.class).rebuild().findAndAddModules().addModule(new NativeMetadataRevisionJsonModule()).build();
        assertJson(json, row.get("result_json"), receipt);
        var original = receipt.operation() == Operation.APPLY ? receipt : repository.findReceipt(access, receipt.revertsApplicationId()).orElseThrow().receipt();
        assertThat(original.operation()).isEqualTo(Operation.APPLY);
        assertThat(original.installationId()).isEqualTo(receipt.installationId());
        var originals = original.items().stream().collect(Collectors.toMap(item -> item.plan().source(), Function.identity()));
        assertThat(receipt.items()).hasSize(original.items().size());
        assertThat(receipt.items().stream().map(item -> item.plan().source())).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(originals.keySet());
        var rows = jdbc.queryForList("select * from metadata_release_application_item where app_id=? and application_id=? order by item_no", access.appId(), receipt.id());
        assertThat(rows).hasSize(receipt.items().size());
        for (int index = 0; index < rows.size(); index++) {
            var item = receipt.items().get(index);
            var fact = rows.get(index);
            var key = item.plan().key();
            assertThat(item.nativeVersion().key()).isEqualTo(key);
            assertThat(item.nativeVersion().source()).isEqualTo(item.plan().source());
            assertThat(item.before().key()).isEqualTo(key);
            assertThat(item.after().key()).isEqualTo(key);
            assertThat(item.plan().preparation().owner()).isEqualTo(key.owner());
            if (key.owner().scope().equals(MetadataScope.GLOBAL)) {
                assertThat(key.owner().appId()).isNull();
                assertThat(key.owner().tenantId()).isNull();
            } else {
                assertThat(key.owner().appId()).isEqualTo(access.appId());
                if (key.owner().scope().equals(MetadataScope.APP)) assertThat(key.owner().tenantId()).isNull();
                else assertThat(key.owner().tenantId()).isPositive();
            }
            assertThat(fact).containsEntry("schema_version", 2).containsEntry("item_no", index)
                    .containsEntry("app_id", access.appId()).containsEntry("application_id", receipt.id())
                    .containsEntry("resource_type", key.resourceType()).containsEntry("resource_code", key.resourceCode())
                    .containsEntry("owner_scope", key.owner().scope().name()).containsEntry("owner_app_id", key.owner().appId())
                    .containsEntry("owner_tenant_id", key.owner().tenantId()).containsEntry("resource_id", item.nativeVersion().resourceId())
                    .containsEntry("installed_version_id", item.plan().installedVersionId()).containsEntry("local_version_id", item.nativeVersion().versionId())
                    .containsEntry("action", item.plan().action().name()).containsEntry("content_digest", item.nativeVersion().contentDigest())
                    .containsEntry("dependencies_digest", item.nativeVersion().dependenciesDigest()).containsEntry("binding_digest", item.nativeVersion().bindingDigest());
            assertJson(json, fact.get("source_ref_json"), item.plan().source());
            assertJson(json, fact.get("before_head_json"), item.before());
            assertJson(json, fact.get("after_head_json"), item.after());
            assertJson(json, fact.get("native_revision_json"), item.nativeVersion().revision());
            assertJson(json, fact.get("snapshot_json"), item);
            var reference = item.plan().preparation();
            var material = environment.bean(InstallationMaterialRepository.class).findById(new InstallationMaterialRepository.Scope(
                    access.appId(), access.operationTenantId(), receipt.installationId(), reference.planRevision()), reference.materialId()).orElseThrow();
            assertThat(material.artifact().ref()).isEqualTo(reference.source());
            assertThat(material.owner()).isEqualTo(key.owner());
            assertThat(material.materialDigest()).isEqualTo(reference.materialDigest());
            assertOwningAction(jdbc, access, receipt, original, originals.get(item.plan().source()));
            rejectMutation(jdbc, "update metadata_release_application_item set snapshot_json=snapshot_json where app_id=? and application_id=? and item_no=?",
                    access.appId(), receipt.id(), index);
            rejectMutation(jdbc, "delete from metadata_release_application_item where app_id=? and application_id=? and item_no=?", access.appId(), receipt.id(), index);
        }
        rejectMutation(jdbc, "update metadata_release_application set result_json=result_json where app_id=? and id=?", access.appId(), receipt.id());
        rejectMutation(jdbc, "delete from metadata_release_application where app_id=? and id=?", access.appId(), receipt.id());
        assertThat(repository.findReceipt(access, receipt.id()).orElseThrow()).isEqualTo(stored);
        assertThat(jdbc.queryForList("select * from metadata_release_application_item where app_id=? and application_id=? order by item_no", access.appId(), receipt.id())).isEqualTo(rows);
    }

    private static void assertOwningAction(JdbcTemplate jdbc, ReleaseAccess access, Receipt receipt, Receipt original,
            AppliedItem published) {
        // REUSE makes no publication ownership claim. Its existing native version and the central receipt are still checked above.
        if (published.plan().action().reusesVersion()) return;
        var key = published.plan().key();
        var prepared = published.plan().preparation();
        Long installedVersion = published.nativeVersion().versionId();
        assertThat(installedVersion).isPositive();
        var reference = new NativeInstallationReference(prepared.installationId(), prepared.planRevision(), prepared.materialDigest());
        boolean restoring = receipt.operation() == Operation.REVERT;
        String type = key.resourceType();
        if (JOURNALED.contains(type)) {
            String nativeCode = nativeJournalCode(jdbc, published);
            var publication = journal(jdbc, key, nativeCode, reference, installedVersion, "INSTALL");
            assertActor(publication, "actor_type", "actor_id", original.appliedBy());
            assertEntry(publication, access, "entry_app_id", "operation_tenant_id");
            if (restoring) {
                var action = journal(jdbc, key, nativeCode, reference, installedVersion, published.plan().action().pinned() ? "WITHDRAW" : "RESTORE");
                assertActor(action, "actor_type", "actor_id", access.actor().id());
                assertEntry(action, access, "entry_app_id", "operation_tenant_id");
            }
        } else if (BI_KINDS.containsKey(type) || type.equals("REPORT_VERSION")) {
            boolean report = type.equals("REPORT_VERSION");
            String table = report ? "report_native_publication" : "bi_native_publication";
            var publication = jdbc.queryForMap("select * from " + table + " where app_id=? and version_id=?", access.appId(), installedVersion);
            assertThat(publication).containsEntry("installation_id", reference.installationId()).containsEntry("plan_revision", reference.planRevision())
                    .containsEntry("material_digest", reference.materialDigest()).containsEntry("version_id", installedVersion)
                    .containsEntry(report ? "definition_id" : "resource_id", published.nativeVersion().resourceId())
                    .containsEntry("published_by", original.appliedBy()).containsEntry("disposition", published.plan().action().pinned() ? "PINNED" : "CURRENT");
            if (!report) assertThat(publication).containsEntry("kind", BI_KINDS.get(type));
            if (restoring) {
                var withdrawal = jdbc.queryForMap("select * from " + table + "_withdrawal where app_id=? and version_id=?", access.appId(), installedVersion);
                assertThat(withdrawal).containsEntry("withdrawn_by", access.actor().id());
            }
        } else if (EXCHANGE_KINDS.containsKey(type)) {
            var publication = jdbc.queryForMap("select * from exchange_installation_publication where app_id=? and resource_type=? and version_id=? and installation_id=? and plan_revision=? and material_digest=?",
                    access.appId(), EXCHANGE_KINDS.get(type), installedVersion, reference.installationId(), reference.planRevision(), reference.materialDigest());
            assertThat(publication).containsEntry("owner_scope", key.owner().scope().name()).containsEntry("owner_tenant_id", key.owner().tenantId())
                    .containsEntry("resource_id", published.nativeVersion().resourceId()).containsEntry("published_by", original.appliedBy())
                    .containsEntry("operation_tenant_id", access.operationTenantId()).containsEntry("disposition", published.plan().action().pinned() ? "PINNED" : "CURRENT");
            if (restoring) {
                var action = jdbc.queryForMap("select * from exchange_installation_restoration where app_id=? and installation_id=? and operation_tenant_id=? and resource_type=? and version_id=?",
                        access.appId(), reference.installationId(), access.operationTenantId(), EXCHANGE_KINDS.get(type), installedVersion);
                assertThat(action).containsEntry("restored_by", access.actor().id());
            }
        } else if (type.equals("MESSAGE_TEMPLATE")) {
            var publication = jdbc.queryForMap("select * from message_template_installation_publication where template_id=?", installedVersion);
            assertThat(publication).containsEntry("app_id", key.owner().appId()).containsEntry("owner_tenant_id", key.owner().tenantId())
                    .containsEntry("template_code", key.resourceCode()).containsEntry("installation_id", reference.installationId())
                    .containsEntry("plan_revision", reference.planRevision()).containsEntry("material_digest", reference.materialDigest());
            assertActor(publication, "published_by_type", "published_by_id", original.appliedBy());
            assertEntry(publication, access, "entry_app_id", "entry_tenant_id");
            if (restoring) {
                var action = jdbc.queryForMap("select * from metadata_native_installation_action where resource_type='MESSAGE_TEMPLATE' and action='RESTORE' and native_version_id=?", installedVersion);
                assertActor(action, "actor_type", "actor_id", access.actor().id());
                assertEntry(action, access, "entry_app_id", "operation_tenant_id");
            }
        } else if (type.equals("CACHE_POLICY") || type.equals("MESSAGE_EVENT_RULE")) {
            String nativeKey = type.equals("MESSAGE_EVENT_RULE") ? published.nativeVersion().resourceId().toString() : key.resourceCode();
            var publication = selection(jdbc, key, nativeKey, reference, "INSTALL");
            assertThat(publication).containsEntry("selected_revision_id", installedVersion).containsEntry("acted_by", original.appliedBy());
            assertEntry(publication, access, "entry_app_id", "entry_tenant_id");
            if (restoring) {
                var action = selection(jdbc, key, nativeKey, reference, "RESTORE");
                assertThat(action).containsEntry("acted_by", access.actor().id()).containsEntry("previous_revision_id", installedVersion);
                assertEntry(action, access, "entry_app_id", "entry_tenant_id");
            }
        } else throw new AssertionError("No owning action audit assertion registered for " + type);
    }

    private static String nativeJournalCode(JdbcTemplate jdbc, AppliedItem item) {
        var key = item.plan().key();
        if (key.resourceType().startsWith("SANDBOX_")) return key.resourceCode() + ":" + item.plan().source().version();
        if (key.resourceType().equals("AGENT_POLICY")) {
            // Target-specific policy journals use the real native target ID, whereas portable identities use logical references.
            return jdbc.queryForObject("""
                    select policy_code || ':' || policy_scope || case when scope_ref_id is null then '' else ':' || scope_ref_id::text end
                    from agent_policy where app_id=? and tenant_id is not distinct from ?::bigint and id=?
                    """, String.class, key.owner().appId(), key.owner().tenantId(), item.nativeVersion().versionId());
        }
        return key.resourceCode();
    }

    private static Map<String, Object> journal(JdbcTemplate jdbc, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey key,
            String nativeCode, NativeInstallationReference reference, Long version, String action) {
        return jdbc.queryForMap("""
                select * from metadata_native_installation_action where resource_type=? and owner_scope=?
                  and owner_app_id is not distinct from ?::bigint and owner_tenant_id is not distinct from ?::bigint and resource_code=?
                  and installation_id=? and plan_revision=? and material_digest=? and native_version_id=? and action=?
                """, key.resourceType(), key.owner().scope().name(), key.owner().appId(), key.owner().tenantId(), nativeCode,
                reference.installationId(), reference.planRevision(), reference.materialDigest(), version, action);
    }

    private static Map<String, Object> selection(JdbcTemplate jdbc, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey key,
            String nativeKey, NativeInstallationReference reference, String action) {
        return jdbc.queryForMap("""
                select a.* from metadata_installation_selection_action a join metadata_publication_head h on h.id=a.head_id
                where h.resource_type=? and h.resource_key=? and h.metadata_scope=? and h.app_id is not distinct from ?::bigint
                  and h.tenant_id is not distinct from ?::bigint and a.installation_id=? and a.plan_revision=? and a.material_digest=? and a.action=?
                """, key.resourceType(), nativeKey, key.owner().scope().name(), key.owner().appId(), key.owner().tenantId(),
                reference.installationId(), reference.planRevision(), reference.materialDigest(), action);
    }

    private static void assertActor(Map<String, Object> row, String type, String id, Long actorId) {
        assertThat(row).containsEntry(type, "SYS_USER").containsEntry(id, actorId);
    }

    private static void assertEntry(Map<String, Object> row, ReleaseAccess access, String app, String tenant) {
        assertThat(row).containsEntry(app, access.appId()).containsEntry(tenant, access.operationTenantId());
    }

    private static void assertJson(ObjectMapper json, Object persisted, Object expected) {
        try { assertThat(json.readTree(persisted.toString())).isEqualTo(json.readTree(json.writeValueAsString(expected))); }
        catch (tools.jackson.core.JacksonException invalid) { throw new AssertionError("Actual persisted application JSON is invalid", invalid); }
    }

    private static void rejectMutation(JdbcTemplate jdbc, String sql, Object... parameters) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThatThrownBy(() -> jdbc.update(sql, parameters)).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("metadata application records are immutable");
    }
}
