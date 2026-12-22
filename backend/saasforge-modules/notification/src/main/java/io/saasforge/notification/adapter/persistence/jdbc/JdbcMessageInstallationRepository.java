package io.saasforge.notification.adapter.persistence.jdbc;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Projection;
import io.saasforge.notification.port.MessageInstallationRepository;
import java.util.Optional;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcMessageInstallationRepository implements MessageInstallationRepository {
    private final JdbcTemplate jdbc;
    private final tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    public JdbcMessageInstallationRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    @Override public void lockRuleCode(NativeMetadataOwner owner, String ruleCode) {
        MetadataWriteTransaction.requireWriteTransaction(); require(owner, ruleCode);
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", result -> { },
                "notification-rule:" + owner.appId() + ":" + owner.scope() + ":" + owner.tenantId() + ":" + ruleCode);
    }
    @Override public void recordRuleSelection(MetadataInstallationSelection selection, MessageEventRule before, MessageEventRule after) {
        MetadataWriteTransaction.requireWriteTransaction();
        if (jdbc.update("""
                insert into message_rule_installation_status(head_id, publication_version, rule_id, previous_status, selected_status, native_version_no)
                select id, ?, ?, ?, ?, ? from metadata_publication_head where id=? and version_no=?
                """, selection.after().versionNo(), after.id(), before == null ? null : before.status().name(), after.status().name(),
                after.versionNo(), selection.headId(), selection.after().versionNo()) != 1) {
            throw new IllegalStateException("Rule installation action missing");
        }
    }
    @Override public Optional<RuleRestoration> ruleRestoration(NativeMetadataOwner owner, Long ruleId, MetadataPublicationHead current,
            NativeInstallationReference preparation) {
        require(owner, current.identity().resourceKey());
        return jdbc.query("""
                select s.previous_status,a.previous_revision_id,a.authored_draft_revision_id from message_rule_installation_status s
                join metadata_installation_selection_action a on a.head_id=s.head_id and a.publication_version=s.publication_version
                join message_event_rule r on r.id=s.rule_id
                where s.rule_id=? and s.head_id=? and s.publication_version=? and r.app_id=? and r.tenant_id is not distinct from ?::bigint
                    and r.version_no=s.native_version_no and r.status=s.selected_status
                    and a.action='INSTALL' and a.installation_id=? and a.plan_revision=? and a.material_digest=?
                """, (row, index) -> new RuleRestoration(row.getString("previous_status") != null,
                        row.getString("previous_status") == null ? null : MessageEventRuleStatus.valueOf(row.getString("previous_status")),
                        row.getObject("previous_revision_id", Long.class), row.getObject("authored_draft_revision_id", Long.class)),
                ruleId, current.id(), current.versionNo(), owner.appId(), owner.tenantId(), preparation.installationId(),
                preparation.planRevision(), preparation.materialDigest()).stream().findFirst();
    }
    @Override public void lockTemplateCode(NativeMetadataOwner owner, String code) {
        MetadataWriteTransaction.requireWriteTransaction(); require(owner, code);
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", result -> { },
                "notification-template:" + owner.appId() + ":" + owner.scope() + ":" + owner.tenantId() + ":" + code);
    }
    @Override public void recordTemplatePublication(TemplatePublication fact, MessageTemplate published) {
        MetadataWriteTransaction.requireWriteTransaction(); require(fact.owner(), published.templateCode());
        if (!Objects.equals(fact.publishedId(), published.id()) || !Objects.equals(fact.owner().appId(), published.appId())
                || !Objects.equals(fact.owner().tenantId(), published.tenantId())) throw new IllegalArgumentException("Template publication owner mismatch");
        jdbc.update("""
                insert into message_template_installation_publication(template_id,app_id,owner_tenant_id,template_code,installation_id,
                    plan_revision,material_digest,before_state_digest,previous_selection_json,published_by_type,published_by_id,
                    entry_app_id,entry_tenant_id,published_at)
                values(?,?,?,?,?,?,?,?,?::jsonb,'SYS_USER',?,?,?,?)
                """, published.id(), published.appId(), published.tenantId(), published.templateCode(), fact.preparation().installationId(),
                fact.preparation().planRevision(), fact.preparation().materialDigest(), fact.beforeStateDigest(), mapper.valueToTree(fact.previousSelection()).toString(),
                fact.actorId(), fact.entryAppId(), fact.entryTenantId(), java.sql.Timestamp.from(fact.at()));
    }
    @Override public Optional<TemplatePublication> templatePublication(NativeMetadataOwner owner, String code, Long id, NativeInstallationReference preparation) {
        require(owner, code);
        return jdbc.query("""
                select f.* from message_template_installation_publication f join message_template t on t.id=f.template_id
                where f.template_id=? and f.app_id=? and f.owner_tenant_id is not distinct from ?::bigint and f.template_code=?
                    and t.app_id=f.app_id and t.tenant_id is not distinct from f.owner_tenant_id and t.template_code=f.template_code
                    and f.installation_id=? and f.plan_revision=? and f.material_digest=?
                """, (row, index) -> {
                    try {
                        return new TemplatePublication(owner, preparation, row.getLong("template_id"), row.getString("before_state_digest"),
                                mapper.readValue(row.getString("previous_selection_json"), Projection.class), row.getLong("published_by_id"),
                                row.getLong("entry_app_id"), row.getLong("entry_tenant_id"), row.getTimestamp("published_at").toInstant());
                    } catch (tools.jackson.core.JacksonException failure) { throw new IllegalStateException("Invalid native template installation evidence", failure); }
                }, id, owner.appId(), owner.tenantId(), code, preparation.installationId(), preparation.planRevision(), preparation.materialDigest())
                .stream().findFirst();
    }
    private static void require(NativeMetadataOwner owner, String code) {
        if (owner == null || owner.scope().equals(MetadataScope.GLOBAL) || code == null || code.isBlank() || code.length() > 100)
            throw new IllegalArgumentException("Exact notification metadata owner and code required");
    }
}
