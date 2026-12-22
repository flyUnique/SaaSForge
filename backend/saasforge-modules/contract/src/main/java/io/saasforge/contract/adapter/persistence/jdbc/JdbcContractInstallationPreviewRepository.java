package io.saasforge.contract.adapter.persistence.jdbc;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Database witness only; rendering, File access and target validation use owning services outside transactions. */
public final class JdbcContractInstallationPreviewRepository implements ContractInstallationPreviewRepository {
    private final JdbcTemplate jdbc;
    private final DocumentTemplateContentCodec documents;
    private final tools.jackson.databind.ObjectMapper json=JsonContractSupport.strictMapper();
    public JdbcContractInstallationPreviewRepository(JdbcTemplate jdbc,DocumentTemplateContentCodec documents) { this.jdbc=Objects.requireNonNull(jdbc);this.documents=Objects.requireNonNull(documents); }
    @Override public String dependenciesDigest(ContractTemplateDefinition definition) {
        var app=definition.document().appId();var options=definition.options();var witness=new LinkedHashMap<String,Object>();
        var entities=options.entities().stream().map(value -> value.referenceId()).toList();
        var signers=options.signers().stream().map(value -> value.referenceId()).toList();var seals=options.seals().stream().map(value -> value.referenceId()).toList();
        witness.put("entities",selected("contract_signing_entity",app,entities));witness.put("authorizations",selected("contract_signing_entity_signer",app,signers));
        witness.put("seals",selected("contract_seal_profile",app,seals));
        var profiles=new ArrayList<Object>();
        for (var id : signers) profiles.addAll(jdbc.query("""
                select to_jsonb(s)::text from contract_signer_profile s
                join contract_signing_entity_signer a on a.app_id=s.app_id and a.signer_profile_id=s.id where a.app_id=? and a.id=?
                """,(row,index)->tree(row.getString(1)),app,id));
        witness.put("signers",profiles);
        var pin=definition.document();
        var revisions=jdbc.query("select snapshot_json,digest from document_template_revision where app_id=? and template_id=? and id=?",
                (row,index)->new String[]{row.getString(1),row.getString(2)},app,pin.templateId(),pin.revisionId());
        if (revisions.size()!=1) throw invalid();
        var revision=revisions.getFirst();var content=documents.decode(revision[0]);
        if (!content.template().appId().equals(app) || !content.template().id().equals(pin.templateId())) throw invalid();
        var source=content.template().source();
        if (source.type()!=io.saasforge.document.domain.DocumentTemplateSourceType.FILE_ASSET) throw invalid();
        witness.put("documentRevisionDigest",revision[1]);witness.put("documentMappingId",pin.mappingId());
        var files=jdbc.query("select to_jsonb(f)::text from file_asset f where tenant_id=? and file_code=?",
                (row,index)->tree(row.getString(1)),source.fileTenantId(),source.fileCode());
        if (files.size()!=1) throw invalid();witness.put("sourceFile",files.getFirst());
        return Sha256Digests.bytes(JsonContractSupport.canonicalJson(json.valueToTree(witness)).getBytes(StandardCharsets.UTF_8));
    }
    @Override public String lockDependencies(ContractTemplateDefinition definition) {
        writeTransaction();var app=definition.document().appId();var options=definition.options();
        lockSelected("contract_signing_entity",app,options.entities().stream().map(value -> value.referenceId()).toList());
        var authorizations=options.signers().stream().map(value -> value.referenceId()).toList();
        lockSelected("contract_signing_entity_signer",app,authorizations);
        var profiles=new ArrayList<Long>();
        for (var id:authorizations) profiles.addAll(jdbc.queryForList("select signer_profile_id from contract_signing_entity_signer where app_id=? and id=?",Long.class,app,id));
        lockSelected("contract_signer_profile",app,profiles);
        lockSelected("contract_seal_profile",app,options.seals().stream().map(value -> value.referenceId()).toList());
        var pin=definition.document();
        var snapshots=jdbc.queryForList("select snapshot_json from document_template_revision where app_id=? and template_id=? and id=? for update",String.class,app,pin.templateId(),pin.revisionId());
        if (snapshots.size()!=1) throw invalid();var source=documents.decode(snapshots.getFirst()).template().source();
        jdbc.queryForList("select id from file_asset where tenant_id=? and file_code=? for update",Long.class,source.fileTenantId(),source.fileCode());
        return dependenciesDigest(definition);
    }
    private void lockSelected(String table,Long app,List<Long> ids) {
        for (var id:ids.stream().distinct().sorted().toList()) jdbc.queryForList("select id from "+table+" where app_id=? and id=? for update",Long.class,app,id);
    }
    private List<Object> selected(String table,Long app,List<Long> ids) {
        var result=new ArrayList<Object>();
        for (var id:ids) { var slot=new LinkedHashMap<String,Object>();slot.put("id",id);
            slot.put("rows",jdbc.query("select to_jsonb(x)::text from "+table+" x where app_id=? and id=?",(row,index)->tree(row.getString(1)),app,id));result.add(slot); }
        return List.copyOf(result);
    }
    @Override public Optional<Request> current(Long app,Long candidate,String digest,Instant now) {
        positive(app);positive(candidate);Objects.requireNonNull(now);
        return jdbc.query("""
                select r.* from contract_installation_preview_request r join async_job j on j.job_id=r.async_job_id
                where r.app_id=? and r.candidate_version_id=? and r.input_digest=? and r.expires_at>?
                    and j.status not in ('FAILED','TIMEOUT','CANCELLED')
                order by r.requested_at desc,r.id desc limit 1
                """,(row,index)->request(row),app,candidate,digest,Timestamp.from(now)).stream().findFirst();
    }
    @Override public Optional<Request> find(Long app,Long id) {
        positive(app);positive(id);return jdbc.query("select * from contract_installation_preview_request where app_id=? and id=?",(row,index)->request(row),app,id).stream().findFirst();
    }
    @Override public Optional<Request> findByJob(Long app,Long jobId) {
        positive(app);positive(jobId);return jdbc.query("select * from contract_installation_preview_request where app_id=? and async_job_id=?",(row,index)->request(row),app,jobId).stream().findFirst();
    }
    @Override public void insert(Request request) {
        writeTransaction();Objects.requireNonNull(request);if (request.jobId()!=null) throw invalid();
        one(jdbc.update("""
                insert into contract_installation_preview_request(id,app_id,candidate_version_id,operation_tenant_id,requested_by,session_id,
                    purpose,target_version_id,publication_action_id,input_digest,baseline_digest,content_digest,dependencies_digest,requested_at,expires_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,request.id(),request.appId(),request.candidateVersionId(),request.operationTenantId(),request.requestedBy(),request.sessionId(),
                request.purpose().name(),request.targetVersionId(),request.publicationActionId(),request.inputDigest(),request.baselineDigest(),request.contentDigest(),request.dependenciesDigest(),Timestamp.from(request.requestedAt()),Timestamp.from(request.expiresAt())));
    }
    @Override public void attachJob(Request request,AsyncJob job) {
        writeTransaction();Objects.requireNonNull(job);
        if (!request.appId().equals(job.sourceAppId()) || !request.operationTenantId().equals(job.tenantId())
                || job.requestedBy().actorType()!=io.saasforge.security.PrincipalType.SYS_USER || !request.requestedBy().equals(job.requestedBy().actorId())
                || !"contract_installation_preview".equals(job.jobType()) || !"CONTRACT_INSTALLATION_PREVIEW".equals(job.bizType())
                || !request.id().toString().equals(job.bizId()) || !request.id().toString().equals(job.payload().get("previewRequestId"))
                || !request.inputDigest().equals(job.payload().get("inputDigest"))) throw invalid();
        one(jdbc.update("update contract_installation_preview_request set async_job_id=? where app_id=? and id=? and async_job_id is null",job.jobId(),request.appId(),request.id()));
    }
    private Object tree(String value) { try { return json.readTree(value); } catch (Exception invalid) { throw invalid(); } }
    private static Request request(ResultSet row) throws SQLException {
        var job=row.getLong("async_job_id");Long id=row.wasNull()?null:job;
        return new Request(row.getLong("id"),row.getLong("app_id"),row.getLong("candidate_version_id"),row.getLong("operation_tenant_id"),row.getLong("requested_by"),row.getLong("session_id"),
                Purpose.valueOf(row.getString("purpose")),row.getLong("target_version_id"),row.getObject("publication_action_id",Long.class),
                row.getString("input_digest"),row.getString("baseline_digest"),row.getString("content_digest"),row.getString("dependencies_digest"),
                row.getTimestamp("requested_at").toInstant(),row.getTimestamp("expires_at").toInstant(),id);
    }
    private static void positive(Long value) { if (value==null || value<=0) throw invalid(); }
    private static void one(int count) { if (count!=1) throw invalid(); }
    private static void writeTransaction() { if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw new IllegalStateException("Native preview write transaction required"); }
    private static IllegalStateException invalid() { return new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED"); }
}
