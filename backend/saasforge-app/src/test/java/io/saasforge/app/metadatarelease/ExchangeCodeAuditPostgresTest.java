package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeQueryMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.exchange.ExchangeTemplateMetadataVersionProvider;
import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionProvider;
import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionRegistrar;
import io.saasforge.dataexchange.application.common.CodeQueryDefinition;
import io.saasforge.dataexchange.application.common.CodeTemplateDefinition;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real repositories, application services, DDL and native readers in two independently scoped Apps. */
class ExchangeCodeAuditPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired CodeExchangeDefinitionRegistrar registrar;
    @Autowired ExchangeApprovalService approval;
    @Autowired ExchangeTemplateRepository templates;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void systemRegistrationSupersessionAdministrationAndRetirementPersistActualFacts(long appId) {
        createSource(appId);
        var first = definition("select id from sample");
        String firstRef = "startup:exchange-code:" + appId + ":v1";
        registrar.synchronize(appId, List.of(provider(first)), firstRef);
        var parent = queries.findAppSharedByCode(appId, "audit-code-query").orElseThrow();
        var firstQuery = queries.findAppSharedVersion(appId, parent.currentPublishedVersionId()).orElseThrow();
        var templateParent = templates.findAppSharedByCode(appId, "audit-code-template").orElseThrow();
        var firstTemplate = templates.findAppSharedVersion(appId, templateParent.currentPublishedVersionId()).orElseThrow();
        assertSystemRow("exchange_query_version", firstQuery.versionId(), firstRef);
        assertSystemRow("exchange_template_version", firstTemplate.versionId(), firstRef);
        assertThat(firstQuery.audit().codeAudit().registration().execution().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(firstQuery.audit().createdBy()).isNull();
        assertThat(firstQuery.audit().approvedBy()).isNull();
        assertThat(firstTemplate.audit().submittedBy()).isNull();
        assertThat(queries.findAppSharedVersion(appId == 1 ? 2L : 1L, firstQuery.versionId())).isEmpty();
        assertThat(templates.findAppSharedVersion(appId == 1 ? 2L : 1L, firstTemplate.versionId())).isEmpty();

        var reader = new ExchangeQueryMetadataVersionProvider(queries, new MetadataSnapshotCodec());
        var identity = new MetadataIdentity(MetadataScope.APP, appId, null, "EXCHANGE_QUERY", parent.queryId().toString());
        var nativeRevision = reader.get(context(appId), identity, firstQuery.versionId());
        assertThat(nativeRevision.changedBy()).isNull();
        assertThat(nativeRevision.changedAt()).isEqualTo(firstQuery.audit().codeAudit().publication().occurredAt());
        assertThat(nativeRevision.snapshot().canonicalJson()).contains("\"actorType\":\"SYSTEM\"", firstRef);
        assertThatThrownBy(() -> reader.get(context(appId == 1 ? 2 : 1), identity, firstQuery.versionId()))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);

        // A no-op synchronization cannot replace immutable provenance with its new invocation reference.
        registrar.synchronize(appId, List.of(provider(first)), "startup:no-op:" + appId);
        assertThat(queries.findAppSharedVersion(appId, firstQuery.versionId()).orElseThrow().audit()).isEqualTo(firstQuery.audit());
        String secondRef = "deployment:exchange-code:" + appId + ":v2";
        registrar.synchronize(appId, List.of(provider(definition("select id, name from sample"))), secondRef);
        var retiredQuery = queries.findAppSharedVersion(appId, firstQuery.versionId()).orElseThrow();
        var retiredTemplate = templates.findAppSharedVersion(appId, firstTemplate.versionId()).orElseThrow();
        assertThat(retiredQuery.status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
        assertThat(retiredQuery.audit().codeAudit().registration()).isEqualTo(firstQuery.audit().codeAudit().registration());
        assertThat(retiredQuery.audit().codeAudit().retirement().execution().actorId()).isNull();
        assertThat(retiredQuery.audit().codeAudit().retirement().execution().executionRef()).isEqualTo(secondRef);
        assertThat(retiredTemplate.audit().codeAudit().retirement().execution().executionRef()).isEqualTo(secondRef);
        var secondQuery = queries.findAppSharedVersion(appId,
                queries.findAppSharedByCode(appId, "audit-code-query").orElseThrow().currentPublishedVersionId()).orElseThrow();

        // The actual administrative entrance preserves the real operator and does not invent a reviewer.
        registrar.synchronizeQueries(context(appId), List.of(definition("select id, changed from sample")));
        var administered = queries.findAppSharedVersion(appId,
                queries.findAppSharedByCode(appId, "audit-code-query").orElseThrow().currentPublishedVersionId()).orElseThrow();
        assertThat(administered.audit().createdBy()).isEqualTo(1L);
        assertThat(administered.audit().submittedBy()).isNull();
        assertThat(administered.audit().approvedBy()).isNull();
        assertThat(administered.audit().codeAudit().publication().execution().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(administered.audit().codeAudit().publication().execution().executionRef()).isEqualTo(context(appId).traceId());
        assertThat(queries.findAppSharedVersion(appId, secondQuery.versionId()).orElseThrow()
                .audit().codeAudit().retirement().execution().actorId()).isEqualTo(1L);
        assertThat(reader.get(context(appId), identity, administered.versionId()).changedBy()).isEqualTo(1L);
        assertThat(reader.get(context(appId), identity, administered.versionId()).snapshot().canonicalJson())
                .contains("\"actorId\":\"1\"", context(appId).traceId());

        // Native administrative retirement is an application-service transition with its own immutable action.
        approval.securityRevoke(context(appId), ExchangeResourceType.QUERY, administered.versionId());
        var revoked = queries.findAppSharedVersion(appId, administered.versionId()).orElseThrow();
        assertThat(revoked.audit().codeAudit().publication()).isEqualTo(administered.audit().codeAudit().publication());
        assertThat(revoked.audit().codeAudit().retirement().execution().actorId()).isEqualTo(1L);
        assertThat(revoked.audit().codeAudit().retirement().execution().executionRef()).isEqualTo(context(appId).traceId());
        assertThat(revoked.isExecutableWhenPinned()).isFalse();
        assertThat(reader.get(context(appId), identity, revoked.versionId()).changedAt())
                .isEqualTo(revoked.audit().codeAudit().retirement().occurredAt());
        approval.securityRevoke(context(appId), ExchangeResourceType.QUERY, firstQuery.versionId());
        assertThat(queries.findAppSharedVersion(appId, firstQuery.versionId()).orElseThrow().audit())
                .isEqualTo(retiredQuery.audit());

        var currentTemplate = templates.findAppSharedVersion(appId,
                templates.findAppSharedByCode(appId, "audit-code-template").orElseThrow().currentPublishedVersionId()).orElseThrow();
        approval.archive(context(appId), ExchangeResourceType.TEMPLATE, currentTemplate.versionId());
        var archivedTemplate = templates.findAppSharedVersion(appId, currentTemplate.versionId()).orElseThrow();
        assertThat(archivedTemplate.audit().codeAudit().retirement().execution().actorId()).isEqualTo(1L);
        var templateReader = new ExchangeTemplateMetadataVersionProvider(templates, new MetadataSnapshotCodec());
        var templateIdentity = new MetadataIdentity(MetadataScope.APP, appId, null, "EXCHANGE_TEMPLATE", templateParent.templateId().toString());
        assertThat(templateReader.get(context(appId), templateIdentity, currentTemplate.versionId()).changedBy()).isEqualTo(1L);

        // Negative SQL probes prove storage rejects forged identity and rewritten immutable facts.
        assertThatThrownBy(() -> jdbc.update("update exchange_query_version set code_registration_actor_id=1 where id=?", firstQuery.versionId()))
                .hasMessageContaining("EXCHANGE_CODE_REGISTRATION_FACT_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("update exchange_query_version set code_retirement_execution_ref='forged' where id=?", firstQuery.versionId()))
                .hasMessageContaining("EXCHANGE_CODE_REGISTRATION_FACT_IMMUTABLE");
    }

    private void createSource(long appId) {
        long id = IdWorker.getId(), versionId = IdWorker.getId();
        var now = Instant.now();
        var version = ExchangeDataSourceVersion.draft(versionId, id, 1, ExchangeConfigSource.CODE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}",
                TenantIsolationMode.SQL_GUARD, 1L, now).submit(1L, now).approve(90002L, now);
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(appId, new ExchangeDataSource(id, appId, "audit-code-source", MetadataScope.APP, null, null, false, now, now));
            sources.createPublishedCodeVersion(appId, version);
            assertThat(sources.compareAndSetAppSharedCurrentPublishedVersion(appId, id, null, versionId, now)).isTrue();
        });
        // Existing human-governed CODE source retains its actual independent review contract.
        var stored = sources.findAppSharedVersion(appId, versionId).orElseThrow();
        assertThat(stored.audit().codeAudit()).isNull();
        assertThat(stored.audit().createdBy()).isEqualTo(1L);
        assertThat(stored.audit().approvedBy()).isEqualTo(90002L);
    }

    private void assertSystemRow(String table, Long id, String ref) {
        var row = jdbc.queryForMap("select created_by,last_edited_by,submitted_by,approved_by,code_registration_actor_type,"
                + "code_registration_actor_id,code_registration_execution_ref,code_publication_actor_type,"
                + "code_publication_actor_id,code_publication_execution_ref from " + table + " where id=?", id);
        assertThat(row.get("created_by")).isNull();
        assertThat(row.get("last_edited_by")).isNull();
        assertThat(row.get("submitted_by")).isNull();
        assertThat(row.get("approved_by")).isNull();
        assertThat(row.get("code_registration_actor_type")).isEqualTo("SYSTEM");
        assertThat(row.get("code_registration_actor_id")).isNull();
        assertThat(row.get("code_registration_execution_ref")).isEqualTo(ref);
        assertThat(row.get("code_publication_actor_type")).isEqualTo("SYSTEM");
        assertThat(row.get("code_publication_actor_id")).isNull();
        assertThat(row.get("code_publication_execution_ref")).isEqualTo(ref);
    }

    private static CodeQueryDefinition definition(String sql) {
        return new CodeQueryDefinition("audit-code-query", sql, QueryDataScope.PLATFORM, "audit-code-source", "{}", "[]", 100, 30, null);
    }

    private static CodeExchangeDefinitionProvider provider(CodeQueryDefinition query) {
        return new CodeExchangeDefinitionProvider() {
            @Override public Collection<CodeQueryDefinition> queries() { return List.of(query); }
            @Override public Collection<CodeTemplateDefinition> templates() {
                return List.of(new CodeTemplateDefinition("audit-code-template", ExchangeDirection.EXPORT,
                        ExchangeProcessingMode.DIRECT_WRITE, null, query.queryCode(), null, null, null, "{}", 100, 30));
            }
        };
    }
}
