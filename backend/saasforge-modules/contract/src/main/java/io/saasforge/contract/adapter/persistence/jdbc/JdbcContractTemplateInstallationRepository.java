package io.saasforge.contract.adapter.persistence.jdbc;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class JdbcContractTemplateInstallationRepository implements ContractTemplateInstallationRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY, getterVisibility = JsonAutoDetect.Visibility.NONE,
            isGetterVisibility = JsonAutoDetect.Visibility.NONE)
    private abstract static class TrustedContextFields { }
    private abstract static class ReferenceNumbers {
        @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ValueSerializer.None.class)
        public abstract Long installationId();
    }
    private abstract static class OwnerNumbers {
        @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ValueSerializer.None.class)
        public abstract Long appId();
        @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ValueSerializer.None.class)
        public abstract Long tenantId();
    }
    public JdbcContractTemplateInstallationRepository(JdbcTemplate jdbc, ObjectMapper prototype) {
        this.jdbc = Objects.requireNonNull(jdbc);
        // Internal persistence uses numeric Long values; the public Web JSON contract remains string IDs.
        var numbers = new tools.jackson.databind.module.SimpleModule();
        var longNumber = new tools.jackson.databind.ValueSerializer<Long>() {
            @Override
            public void serialize(Long value, tools.jackson.core.JsonGenerator generator,
                    tools.jackson.databind.SerializationContext context) {
                generator.writeNumber(value);
            }
        };
        numbers.addSerializer(Long.class, longNumber);
        numbers.addSerializer(Long.TYPE, longNumber);
        this.json = JsonContractSupport.strictCopy(prototype).rebuild()
                .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .addModule(numbers)
                .addMixIn(SecurityContext.class, TrustedContextFields.class)
                .addMixIn(ContractTemplateVersion.class, TrustedContextFields.class)
                .addMixIn(NativeInstallationReference.class, ReferenceNumbers.class)
                .addMixIn(io.saasforge.metadata.installation.NativeMetadataOwner.class, OwnerNumbers.class)
                .build();
    }
    @Override public State inspect(Long app, String code, boolean lock) {
        positive(app); text(code); if (lock) writeTransaction();
        var roots = jdbc.query("select * from contract_template where app_id=? and template_code=?" + (lock ? " for update" : ""),
                (row,index) -> new State(root(row),row.getBoolean("installation_only"),0,""),app,code);
        if (roots.size() > 1) throw changed();
        if (roots.isEmpty()) return new State(null,false,0,"null");
        var root = roots.getFirst(); var state = new LinkedHashMap<String,Object>();
        state.put("root", read(jdbc.queryForObject("select to_jsonb(t)::text from contract_template t where app_id=? and id=?",String.class,app,root.root().id())));
        for (var table : List.of("contract_template_version","contract_template_change_log","contract_template_installation_candidate"))
            state.put(table, rows(table,"template_id",app,root.root().id()));
        for (var table : List.of("contract_template_signing_policy","contract_template_entity_option","contract_template_signer_option","contract_template_seal_option"))
            state.put(table, read(jdbc.queryForObject("select coalesce(jsonb_agg(to_jsonb(x) order by x.id),'[]'::jsonb)::text from " + table
                    + " x where x.app_id=? and x.template_version_id in (select id from contract_template_version where app_id=? and template_id=?)",
                    String.class,app,app,root.root().id())));
        var latest = jdbc.queryForObject("""
                select coalesce(max(version_no),0) from (
                    select version_no from contract_template_version where app_id=? and template_id=?
                    union all select business_version as version_no from contract_template_installation_candidate where app_id=? and template_id=?
                ) versions
                """,Integer.class,app,root.root().id(),app,root.root().id());
        return new State(root.root(),root.installationOnly(),Objects.requireNonNull(latest),JsonContractSupport.canonicalJson(json.valueToTree(state)));
    }
    @Override public void createRoot(ContractTemplate template) {
        writeTransaction(); Objects.requireNonNull(template);
        if (template.status()!=ContractTemplateStatus.DRAFT || template.currentPublishedVersionId()!=null || template.versionNo()!=0) throw changed();
        one(jdbc.update("""
                insert into contract_template(id,app_id,template_code,template_name,biz_scene,status,description,created_by,updated_by,created_at,updated_at,version_no,installation_only)
                values(?,?,?,?,?,'DRAFT',?,?,?,?,?,0,true)
                """,template.id(),template.appId(),template.templateCode(),template.templateName(),template.bizScene(),template.description(),
                template.createdBy(),template.updatedBy(),timestamp(template.createdAt()),timestamp(template.updatedAt())));
    }
    @Override public Candidate reserve(SecurityContext original, NativeInstallationReference reference, ContractTemplateDefinition definition,
            ContractTemplateVersion draft, DocumentTemplateInstallationService.Prepared document, State expected, Instant at) {
        writeTransaction(); Objects.requireNonNull(expected); Objects.requireNonNull(expected.root());
        var current = inspect(original.appId(),definition.templateCode(),true);
        if (!current.equals(expected) || !draft.templateId().equals(current.root().id()) || draft.versionNo()!=Math.addExact(current.latestBusinessVersion(),1)) throw changed();
        var candidate = new Candidate(draft,definition,reference,original,document,io.saasforge.common.crypto.Sha256Digests.bytes(current.fullNativeJson().getBytes(StandardCharsets.UTF_8)),current.root().currentPublishedVersionId(),at);
        bounded(encode(definition),262144); bounded(encode(draft),262144);
        var encoded = encode(candidate); bounded(encoded,1048576);
        one(jdbc.update("""
                insert into contract_template_installation_candidate(version_id,app_id,template_id,template_code,business_version,
                    document_template_id,document_revision_id,document_mapping_id,installation_id,plan_revision,material_digest,
                    prepared_by,operation_tenant_id,session_id,prepared_at,candidate_digest,candidate_json)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
                """,draft.id(),draft.appId(),draft.templateId(),definition.templateCode(),draft.versionNo(),draft.documentTemplateId(),draft.documentRevisionId(),
                draft.documentMappingId(),reference.installationId(),reference.planRevision(),reference.materialDigest(),original.actor().actorId(),original.tenantId(),
                original.sessionId(),timestamp(at),io.saasforge.common.crypto.Sha256Digests.bytes(JsonContractSupport.canonicalJson(json.valueToTree(candidate)).getBytes(StandardCharsets.UTF_8)),encoded));
        one(jdbc.update("""
                update contract_template set version_no=version_no+1,updated_by=?,updated_at=?
                where app_id=? and id=? and version_no=?
                """,original.actor().actorId(),timestamp(at),draft.appId(),draft.templateId(),current.root().versionNo()));
        return find(draft.appId(),definition.templateCode(),reference).orElseThrow(JdbcContractTemplateInstallationRepository::changed);
    }
    @Override public Optional<Candidate> find(Long app, String code, NativeInstallationReference reference) {
        positive(app); text(code); Objects.requireNonNull(reference);
        return jdbc.query("""
                select candidate_json::text,candidate_digest from contract_template_installation_candidate
                where app_id=? and template_code=? and installation_id=? and plan_revision=? and material_digest=?
                """,(row,index)->decode(row.getString(1),row.getString(2)),app,code,reference.installationId(),reference.planRevision(),reference.materialDigest()).stream().findFirst();
    }
    @Override public Optional<Candidate> findById(Long app, Long version) {
        positive(app); positive(version);
        return jdbc.query("select candidate_json::text,candidate_digest from contract_template_installation_candidate where app_id=? and version_id=?",
                (row,index)->decode(row.getString(1),row.getString(2)),app,version).stream().findFirst();
    }
    private Object rows(String table, String resource, Long app, Long root) {
        return read(jdbc.queryForObject("select coalesce(jsonb_agg(" + (table.endsWith("candidate") ? "to_jsonb(x)-\'candidate_json\'" : "to_jsonb(x)") + " order by x." + (table.endsWith("candidate") ? "version_id" : "id")
                + "),'[]'::jsonb)::text from " + table + " x where app_id=? and " + resource + "=?",String.class,app,root));
    }
    private Object read(String value) { try { return json.readTree(value); } catch (Exception invalid) { throw changed(); } }
    private String encode(Object value) { try { return json.writeValueAsString(value); } catch (Exception invalid) { throw new IllegalArgumentException("CONTRACT_INSTALLATION_CONTENT_INVALID",invalid); } }
    private Candidate decode(String value,String expectedDigest) {
        try {
            var digest=io.saasforge.common.crypto.Sha256Digests.bytes(JsonContractSupport.canonicalJson(json.readTree(value)).getBytes(StandardCharsets.UTF_8));
            if (!digest.equals(expectedDigest)) throw new IllegalStateException("Candidate body digest changed");
            return json.readValue(value,Candidate.class);
        } catch (Exception invalid) { throw new IllegalStateException("CONTRACT_INSTALLATION_CONTENT_INVALID",invalid); }
    }
    private static ContractTemplate root(ResultSet row) throws SQLException {
        return new ContractTemplate(row.getLong("id"),row.getLong("app_id"),row.getString("template_code"),row.getString("template_name"),row.getString("biz_scene"),
                ContractTemplateStatus.valueOf(row.getString("status")),nullable(row,"current_published_version_id"),row.getString("description"),row.getLong("created_by"),
                row.getLong("updated_by"),row.getTimestamp("created_at").toInstant(),row.getTimestamp("updated_at").toInstant(),row.getLong("version_no"));
    }
    private static Long nullable(ResultSet row,String name) throws SQLException { var value=row.getLong(name); return row.wasNull()?null:value; }
    private static Timestamp timestamp(Instant value) { return Timestamp.from(value); }
    private static void bounded(String value,int bytes) { if (value.getBytes(StandardCharsets.UTF_8).length>bytes) throw new IllegalArgumentException("CONTRACT_INSTALLATION_CONTENT_TOO_LARGE"); }
    private static void positive(Long value) { if (value==null || value<=0) throw new IllegalArgumentException("Invalid native identity"); }
    private static void text(String value) { if (value==null || value.isBlank()) throw new IllegalArgumentException("Missing native code"); }
    private static void one(int changed) { if (changed!=1) throw changed(); }
    private static void writeTransaction() { if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw new IllegalStateException("Native write transaction required"); }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT,"CONTRACT_INSTALLATION_CHANGED","Exact contract installation state changed"); }
}
