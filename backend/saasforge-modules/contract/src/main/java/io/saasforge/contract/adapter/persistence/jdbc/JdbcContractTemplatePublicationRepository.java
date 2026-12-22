package io.saasforge.contract.adapter.persistence.jdbc;

import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** Exact publication queries require immutable version snapshots and current resource authorization. */
public final class JdbcContractTemplatePublicationRepository implements ContractTemplatePublicationRepository {
    private final JdbcTemplate jdbc;
    private final io.saasforge.contract.application.ContractTemplateDefinitionCodec contentCodec = new io.saasforge.contract.application.ContractTemplateDefinitionCodec();
    public JdbcContractTemplatePublicationRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }
    @Override public Optional<Publication> findByVersion(Long appId, String code, Long versionId) {
        positive(versionId); return find(appId, code, "v.id", versionId);
    }
    @Override public Optional<Publication> findByBusinessVersion(Long appId, String code, int version) {
        if (version <= 0) throw new IllegalArgumentException("Invalid native business version");
        return find(appId, code, "v.version_no", version);
    }
    private Optional<Publication> find(Long appId, String code, String selector, Object version) {
        positive(appId); if (code == null || code.isBlank()) throw new IllegalArgumentException("Missing native code");
        return jdbc.query("""
                select c.id,c.app_id,c.template_id,c.version_id,v.version_no,c.operator_id,c.created_at,
                    (c.snapshot->'publicationContent')::text as content_json
                from contract_template_change_log c
                join contract_template_version v on v.app_id=c.app_id and v.template_id=c.template_id and v.id=c.version_id
                join contract_template t on t.app_id=c.app_id and t.id=c.template_id
                where c.app_id=? and t.template_code=? and c.action in ('PUBLISH','RESTORE_PUBLISHED')
                    and v.status in ('PUBLISHED','RETIRED') and jsonb_exists(c.snapshot,'publicationContent')
                    and jsonb_typeof(c.snapshot->'publicationContent')='object' and c.operator_id is not null and
                """ + selector + "=? order by c.created_at,c.id limit 1", (row, index) -> {
                    ContractTemplateDefinition content;
                    try { content = contentCodec.decode(row.getString("content_json")); }
                    catch (Exception invalid) { throw new IllegalStateException("CONTRACT_PUBLICATION_CONTENT_INVALID", invalid); }
                    if (!code.equals(content.templateCode())) throw new IllegalStateException("CONTRACT_PUBLICATION_CONTENT_INVALID");
                    return new Publication(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4), row.getInt(5),
                            content, row.getLong(6), row.getTimestamp(7).toInstant());
                }, appId, code, version).stream().findFirst();
    }
    private static void positive(Long value) { if (value == null || value <= 0) throw new IllegalArgumentException("Invalid native identity"); }
}
