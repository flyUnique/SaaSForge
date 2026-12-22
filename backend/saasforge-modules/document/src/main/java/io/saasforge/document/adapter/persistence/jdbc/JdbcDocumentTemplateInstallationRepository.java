package io.saasforge.document.adapter.persistence.jdbc;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.metadata.installation.NativeInstallationReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** All identities and CAS statements are scoped by the actual App and native compound key. */
public final class JdbcDocumentTemplateInstallationRepository implements DocumentTemplateInstallationRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json = JsonContractSupport.strictMapper();
    public JdbcDocumentTemplateInstallationRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }
    @Override public State inspect(Long app, DocumentTemplateIdentity identity, boolean lock) {
        positive(app); Objects.requireNonNull(identity); if (lock) writeTransaction();
        var roots = jdbc.query("""
                select t.id,t.version_no,t.content_revision_no,t.draft_revision_id,t.published_revision_id,t.updated_at,
                    (to_jsonb(t)-ARRAY['version_no','updated_at','content_revision_no','draft_revision_id','published_revision_id','updated_by_type','updated_by_id','updated_execution_reference'])::text as author_json, t.updated_by_type,t.updated_by_id,t.updated_execution_reference
                from document_template t where t.app_id=? and t.template_code=? and t.template_version=?
                """ + (lock ? " for update" : ""), (row, index) -> new State(row.getLong(1), row.getLong(2), row.getLong(3), nullableLong(row, 4), nullableLong(row, 5),
                        row.getTimestamp(6).toInstant(), new MetadataMaintenanceActor(PrincipalType.valueOf(row.getString(8)), nullableLong(row, 9), row.getString(10)), canonical(row.getString(7)), "[]", List.of(), List.of()), app, identity.templateCode(), identity.templateVersion());
        if (roots.size() > 1) throw changed();
        if (roots.isEmpty()) return new State(null, 0, 0, null, null, null, null, "null", "[]", List.of(), List.of());
        var root = roots.getFirst();
        var mappings = jdbc.queryForObject("""
                select coalesce(jsonb_agg(to_jsonb(m) order by m.id),'[]'::jsonb)::text
                from document_template_mapping m where m.app_id=? and m.template_id=?
                """, String.class, app, root.templateId());
        var revisions = jdbc.query("""
                select id,revision_no,digest,changed_by_type,changed_by,execution_reference,changed_at
                from document_template_revision where app_id=? and template_id=? order by revision_no limit 10001
                """, (row, index) -> new RevisionFact(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), nullableLong(row, 5), row.getString(6), row.getTimestamp(7).toInstant()), app, root.templateId());
        if (revisions.size() > 10000) throw changed();
        var actions = jdbc.query("select id,revision_id,published_by,published_at from document_template_publication_action where app_id=? and template_id=? order by id",
                (row, index) -> new Publication(row.getLong(1), row.getLong(2), row.getLong(3), row.getTimestamp(4).toInstant()), app, root.templateId());
        return new State(root.templateId(), root.rowVersionNo(), root.revisionNo(), root.draftRevisionId(), root.publishedRevisionId(), root.updatedAt(), root.updatedBy(),
                root.authorJson(), canonical(mappings), revisions, actions);
    }
    @Override public void createInstallationRoot(DocumentTemplateContent content, MetadataMaintenanceActor actor, Instant at) {
        writeTransaction(); requireActor(actor); var template = content.template(); positive(template.appId()); positive(template.id());
        int inserted = jdbc.update("""
                insert into document_template(id,app_id,template_code,template_version,template_name,template_type,source_type,file_tenant_id,file_code,
                    content_type,checksum_sha256,status,config_payload,created_at,updated_at,version_no,installation_only,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference)
                values(?,?,?,?,?,?,'FILE_ASSET',?,?,?,?,'DRAFT',?::jsonb,?,?,0,true,'SYS_USER',?,?,'SYS_USER',?,?)
                """, template.id(), template.appId(), template.templateCode(), template.templateVersion(), template.templateName(), template.templateType().name(),
                template.source().fileTenantId(), template.source().fileCode(), template.contentType(), template.checksumSha256(), encode(template.configPayload()), timestamp(at), timestamp(at), actor.id(), actor.executionReference(), actor.id(), actor.executionReference());
        one(inserted);
    }
    @Override public void reserve(DocumentTemplateRevision revision, State expected, Instant at) {
        writeTransaction(); if (!"SYS_USER".equals(revision.changedByType()) || !revision.templateId().equals(expected.templateId()) || revision.revisionNo()!=expected.revisionNo()+1) throw changed();
        one(jdbc.update("""
                insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,changed_at)
                values(?,?,?,?,?,?,'SYS_USER',?,?)
                """, revision.id(), revision.appId(), revision.templateId(), revision.revisionNo(), revision.snapshotJson(), revision.digest(), revision.changedBy(), timestamp(revision.changedAt())));
        one(jdbc.update("""
                update document_template set content_revision_no=?,version_no=version_no+1,updated_at=?,updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=?
                where app_id=? and id=? and version_no=? and content_revision_no=? and draft_revision_id is not distinct from ? and published_revision_id is not distinct from ?
                """, revision.revisionNo(), timestamp(at), revision.changedBy(), revision.executionReference(), revision.appId(), revision.templateId(), expected.rowVersionNo(), expected.revisionNo(), expected.draftRevisionId(), expected.publishedRevisionId()));
    }
    @Override public Optional<DocumentTemplateRevision> revision(Long app, Long template, Long id) {
        positive(app); positive(template); positive(id);
        return jdbc.query("""
                select id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,execution_reference,changed_at
                from document_template_revision where app_id=? and template_id=? and id=?
                """, (row,index) -> new DocumentTemplateRevision(row.getLong(1),row.getLong(2),row.getLong(3),row.getLong(4),row.getString(5),row.getString(6),
                        row.getString(7),nullableLong(row,8),row.getString(9),row.getTimestamp(10).toInstant()), app,template,id).stream().findFirst();
    }
    @Override public Optional<Candidate> candidate(Long app, DocumentTemplateIdentity identity, NativeInstallationReference reference) {
        positive(app);
        return jdbc.query("""
                select c.* from document_template_installation_candidate c join document_template t on t.app_id=c.app_id and t.id=c.template_id
                where c.app_id=? and t.template_code=? and t.template_version=? and c.installation_id=? and c.plan_revision=? and c.material_digest=?
                """, (row,index) -> new Candidate(row.getLong("app_id"),row.getLong("template_id"),row.getLong("revision_id"),row.getString("resource_code"),reference,
                        row.getLong("preparation_action_id"), nullableLong(row,"before_published_revision_id"),row.getString("baseline_digest"),row.getLong("prepared_by"),row.getLong("operation_tenant_id"),row.getTimestamp("prepared_at").toInstant()),
                app,identity.templateCode(),identity.templateVersion(),reference.installationId(),reference.planRevision(),reference.materialDigest()).stream().findFirst();
    }
    @Override public Optional<Candidate> candidateByRevision(Long app, Long template, Long revision) {
        positive(app); positive(template); positive(revision);
        return jdbc.query("select * from document_template_installation_candidate where app_id=? and template_id=? and revision_id=?",
                (row,index) -> new Candidate(row.getLong("app_id"),row.getLong("template_id"),row.getLong("revision_id"),row.getString("resource_code"),
                        new NativeInstallationReference(row.getLong("installation_id"),row.getLong("plan_revision"),row.getString("material_digest")),
                        row.getLong("preparation_action_id"),nullableLong(row,"before_published_revision_id"),row.getString("baseline_digest"),row.getLong("prepared_by"),
                        row.getLong("operation_tenant_id"),row.getTimestamp("prepared_at").toInstant()), app,template,revision).stream().findFirst();
    }
    @Override public void appendCandidate(Candidate value) {
        writeTransaction(); one(jdbc.update("""
                insert into document_template_installation_candidate(revision_id,app_id,template_id,resource_code,installation_id,plan_revision,material_digest,
                    preparation_action_id,before_published_revision_id,baseline_digest,prepared_by,operation_tenant_id,prepared_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, value.revisionId(),value.appId(),value.templateId(),value.resourceCode(),value.reference().installationId(),value.reference().planRevision(),value.reference().materialDigest(),
                value.preparationActionId(),value.beforePublishedRevisionId(),value.baselineDigest(),value.actorId(),value.operationTenantId(),timestamp(value.at())));
    }
    @Override public void appendEvidence(Evidence value) {
        writeTransaction(); one(jdbc.update("""
                insert into document_template_installation_validation(id,app_id,template_id,candidate_revision_id,validation_revision_id,operation,input_digest,
                    source_digest,preview_digest,baseline_digest,validated_by,operation_tenant_id,validated_at,expires_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, value.id(),value.appId(),value.templateId(),value.candidateRevisionId(),value.validationRevisionId(),value.operation(),value.inputDigest(),value.sourceDigest(),value.previewDigest(),
                value.baselineDigest(),value.actorId(),value.operationTenantId(),timestamp(value.at()),timestamp(value.expiresAt())));
    }
    @Override public Optional<Evidence> evidence(Long app,Long template,Long id) {
        positive(app);positive(template);positive(id);
        return jdbc.query("select * from document_template_installation_validation where app_id=? and template_id=? and id=?",
                (row,index) -> new Evidence(row.getLong("id"),row.getLong("app_id"),row.getLong("template_id"),row.getLong("candidate_revision_id"),nullableLong(row,"validation_revision_id"),
                        row.getString("operation"),row.getString("input_digest"),row.getString("source_digest"),row.getString("preview_digest"),row.getString("baseline_digest"),row.getLong("validated_by"),
                        row.getLong("operation_tenant_id"),row.getTimestamp("validated_at").toInstant(),row.getTimestamp("expires_at").toInstant()),app,template,id).stream().findFirst();
    }
    @Override public Optional<Evidence> latestEvidence(Long app, Long template, Long revision, String operation) {
        positive(app); positive(template); positive(revision);
        if (!List.of("INSTALL", "RESTORE").contains(operation)) throw changed();
        var ids = jdbc.query("""
                select id from document_template_installation_validation
                where app_id=? and template_id=? and candidate_revision_id=? and operation=?
                order by validated_at desc,id desc limit 1
                """, (row, index) -> row.getLong(1), app, template, revision, operation);
        return ids.isEmpty() ? Optional.empty() : evidence(app, template, ids.getFirst());
    }
    @Override public void appendTransition(Transition value) {
        writeTransaction();one(jdbc.update("""
                insert into document_template_installation_transition(id,app_id,template_id,candidate_revision_id,validation_id,journal_action_id,operation,
                    before_row_version_no,before_revision_id,after_revision_id,acted_by,acted_at) values(?,?,?,?,?,?,?,?,?,?,?,?)
                """,value.id(),value.appId(),value.templateId(),value.candidateRevisionId(),value.validationId(),value.journalActionId(),value.operation(),value.beforeRowVersionNo(),
                value.beforeRevisionId(),value.afterRevisionId(),value.actorId(),timestamp(value.at())));
    }
    @Override public void selectPublication(Long app,State expected,Long selected,MetadataMaintenanceActor actor,Instant at) {
        writeTransaction();positive(app); requireActor(actor);
        one(jdbc.update("""
                update document_template set published_revision_id=?,version_no=version_no+1,updated_at=?,updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=?
                where app_id=? and id=? and version_no=? and content_revision_no=? and draft_revision_id is not distinct from ? and published_revision_id is not distinct from ?
                """,selected,timestamp(at),actor.id(),actor.executionReference(),app,expected.templateId(),expected.rowVersionNo(),expected.revisionNo(),expected.draftRevisionId(),expected.publishedRevisionId()));
    }
    @Override public void appendPublication(Long app,Long template,Publication action) {
        writeTransaction();one(jdbc.update("insert into document_template_publication_action(id,app_id,template_id,revision_id,published_by,published_at) values(?,?,?,?,?,?)",
                action.id(),app,template,action.revisionId(),action.actorId(),timestamp(action.at())));
    }
    private static void requireActor(MetadataMaintenanceActor actor) {
        if (Objects.requireNonNull(actor, "actor").type() != PrincipalType.SYS_USER)
            throw changed();
    }
    private String canonical(String value) {
        if (value == null || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1_048_576) throw changed();
        try {return JsonContractSupport.canonicalJson(json.readTree(value));} catch(tools.jackson.core.JacksonException failure) {throw new IllegalArgumentException("Invalid native document JSON",failure);}
    }
    private String encode(Object value) {try{return json.writeValueAsString(value);}catch(tools.jackson.core.JacksonException failure){throw new IllegalArgumentException("Invalid document configuration",failure);}}
    private static Long nullableLong(ResultSet row,int column) throws SQLException {long value=row.getLong(column);return row.wasNull()?null:value;}
    private static Long nullableLong(ResultSet row,String column) throws SQLException {long value=row.getLong(column);return row.wasNull()?null:value;}
    private static Timestamp timestamp(Instant at){return Timestamp.from(Objects.requireNonNull(at));}
    private static void positive(Long value){if(value==null||value<=0)throw changed();}
    private static void one(int count){if(count!=1)throw changed();}
    private static void writeTransaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw changed();}
    private static IllegalStateException changed(){return new IllegalStateException("DOCUMENT_INSTALLATION_PERSISTENCE_CONFLICT");}
}
