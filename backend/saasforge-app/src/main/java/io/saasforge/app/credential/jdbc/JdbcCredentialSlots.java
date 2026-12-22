package io.saasforge.app.credential.jdbc;

import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.MetadataOwner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

public final class JdbcCredentialSlots {
    public static final String BATCH = "EXCHANGE_JDBC";
    public static final String STAGE = "20261110042119";
    public static final String REJECTED_BATCH = "EXCHANGE_JDBC_REJECTED";
    public static final String REJECTED_STAGE = "20261110052645";

    private final JdbcTemplate jdbc;

    public JdbcCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void requireCompleteAdoption() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1 from exchange_data_source_version v join exchange_data_source s on s.id=v.data_source_id
                    where v.credential_mode in ('CONFIG_REF','ENCRYPTED_DB')
                        and v.config_ref is distinct from 'saasforge.data-exchange.sources.current'
                        and v.status in ('DRAFT','PENDING_REVIEW','SEALED','PUBLISHED','ARCHIVED','REJECTED') and v.pinned_execution_allowed
                        and (not exists(select 1 from exchange_jdbc_credential_revision l
                            where l.app_id=s.app_id and l.metadata_scope=s.metadata_scope
                                and l.tenant_id is not distinct from s.tenant_id and l.data_source_version_id=v.id
                                and l.data_source_version_digest=v.content_digest and l.default_for_version)
                            or exists(select 1 from exchange_data_source_config_revision r where r.app_id=s.app_id
                                and r.data_source_version_id=v.id and r.data_source_version_digest=v.content_digest
                                and r.revoked_at is null and r.legacy_import_reference is null and not exists(select 1 from exchange_jdbc_credential_revision l
                                    where l.app_id=r.app_id and l.config_revision_id=r.id)))
                )
                """, Boolean.class))) throw new IllegalStateException("EXCHANGE_JDBC_ADOPTION_INCOMPLETE");
    }

    public record Link(Long revisionId, Long bindingId, Long credentialRevisionId, Long templateRevisionId) { }

    public Optional<Link> find(DataSourceConfigurationRevision revision) {
        return jdbc.query("""
                select config_revision_id,binding_id,credential_revision_id,template_revision_id
                from exchange_jdbc_credential_revision
                where app_id=? and metadata_scope=? and tenant_id is not distinct from cast(? as bigint)
                    and data_source_version_id=? and data_source_version_digest=? and config_revision_id=?
                """, (row, index) -> new Link(row.getLong(1), row.getLong(2), row.getLong(3), row.getObject(4, Long.class)),
                revision.appId(), revision.metadataScope().name(), revision.tenantId(), revision.dataSourceVersionId(),
                revision.dataSourceVersionDigest(), revision.id()).stream().findFirst();
    }

    public Optional<Long> findDefault(MetadataOwner owner, ExchangeDataSourceVersion version) {
        return jdbc.query("""
                select config_revision_id from exchange_jdbc_credential_revision
                where app_id=? and metadata_scope=? and tenant_id is not distinct from cast(? as bigint)
                    and data_source_version_id=? and data_source_version_digest=? and default_for_version
                """, (row, index) -> row.getLong(1), owner.appId(), owner.scope().name(), owner.tenantId(),
                version.versionId(), version.contentDigest()).stream().findFirst();
    }

    public void insert(DataSourceConfigurationRevision revision, Long bindingId, Long credentialRevisionId,
            Long templateRevisionId, boolean defaultForVersion) {
        jdbc.update("""
                insert into exchange_jdbc_credential_revision(app_id,config_revision_id,metadata_scope,tenant_id,
                    data_source_version_id,data_source_version_digest,binding_id,credential_revision_id,
                    template_revision_id,default_for_version) values (?,?,?,?,?,?,?,?,?,?)
                """, revision.appId(), revision.id(), revision.metadataScope().name(), revision.tenantId(),
                revision.dataSourceVersionId(), revision.dataSourceVersionDigest(), bindingId, credentialRevisionId,
                templateRevisionId, defaultForVersion);
    }

    public void lockSource(DataSourceConfigurationRevision revision) {
        if (jdbc.queryForList("""
                select s.id from exchange_data_source s join exchange_data_source_config_revision r
                    on r.app_id=s.app_id and r.data_source_id=s.id
                where s.app_id=? and s.metadata_scope=? and s.tenant_id is not distinct from cast(? as bigint)
                    and s.id=? and r.id=? for update of s,r
                """, Long.class, revision.appId(), revision.metadataScope().name(), revision.tenantId(),
                revision.dataSourceId(), revision.id()).isEmpty()) throw JdbcExecutionAuthority.denied();
    }

    public boolean stillReferenced(Long appId, Long bindingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1 from exchange_jdbc_credential_revision l
                    join exchange_data_source_config_revision r on r.app_id=l.app_id and r.id=l.config_revision_id
                    join exchange_data_source_version v on v.id=r.data_source_version_id and v.data_source_id=r.data_source_id
                        and v.content_digest=l.data_source_version_digest
                    where l.app_id=? and l.binding_id=? and r.revoked_at is null
                        and v.status in ('DRAFT','PENDING_REVIEW','SEALED','PUBLISHED','ARCHIVED','REJECTED') and v.pinned_execution_allowed
                )
                """, Boolean.class, appId, bindingId));
    }

    public boolean detachStaged(Long appId, Long revisionId, Long bindingId) {
        return jdbc.update("""
                delete from exchange_jdbc_credential_revision where app_id=? and config_revision_id=? and binding_id=?
                    and credential_revision_id=config_revision_id and template_revision_id is null
                    and not exists (select 1 from exchange_jdbc_credential_revision
                        where app_id=? and template_revision_id=?)
                """, appId, revisionId, bindingId, appId, revisionId) == 1;
    }
}
