package io.saasforge.dataexchange.domain;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeConfigurationInvariantTest {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");
    private static final String DATA_SOURCE_DIGEST =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @ParameterizedTest
    @ValueSource(longs = {7001L, 7002L, 7003L})
    void reconstructedApprovalAuditAllowsParticipatingIdentityForPrivilegedDecisions(long approvedBy) {
        VersionAudit audit = new VersionAudit(
                7001L,
                7002L,
                7003L,
                approvedBy,
                NOW,
                NOW.plusSeconds(1),
                NOW.plusSeconds(2)
        );

        assertThat(audit.approvedBy()).isEqualTo(approvedBy);
        assertThat(audit.decidedAt()).isEqualTo(NOW.plusSeconds(2));
    }

    @ParameterizedTest
    @ValueSource(longs = {7001L, 7002L, 7003L})
    void normalApprovalAuditStillRejectsEveryParticipatingIdentity(long approvedBy) {
        VersionAudit submittedAudit = VersionAudit.created(7001L, NOW)
                .edit(7002L)
                .submit(7003L, NOW.plusSeconds(1));

        assertThatThrownBy(() -> submittedAudit.approve(approvedBy, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("creator, last editor, or submitter cannot decide the version");
    }

    @Test
    void reconstructedRejectionAuditKeepsApproverNullAndDecisionTime() {
        VersionAudit rejectedAudit = new VersionAudit(
                7001L,
                7002L,
                7003L,
                null,
                NOW,
                NOW.plusSeconds(1),
                NOW.plusSeconds(2)
        );

        assertThat(rejectedAudit.approvedBy()).isNull();
        assertThat(rejectedAudit.decidedAt()).isEqualTo(NOW.plusSeconds(2));
    }

    @Test
    void reconstructedVersionsRejectDigestThatDoesNotMatchImmutableContent() {
        ExchangeDataSourceVersion dataSourceVersion = draftDataSourceVersion();
        assertThatThrownBy(() -> new ExchangeDataSourceVersion(
                dataSourceVersion.versionId(),
                dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionNo(),
                dataSourceVersion.source(),
                dataSourceVersion.databaseType(),
                dataSourceVersion.credentialMode(),
                dataSourceVersion.configRef(),
                dataSourceVersion.credentialEnvelope(),
                "{\"database\":\"tampered\"}",
                dataSourceVersion.resourcePolicyJson(),
                dataSourceVersion.tenantIsolationMode(),
                dataSourceVersion.contentDigest(),
                dataSourceVersion.status(),
                dataSourceVersion.audit(),
                dataSourceVersion.createdAt()
        )).isInstanceOf(IllegalArgumentException.class);

        ExchangeQueryVersion queryVersion = draftQuery(7001L);
        assertThatThrownBy(() -> new ExchangeQueryVersion(queryVersion.versionId(), queryVersion.queryId(), queryVersion.versionNo(), queryVersion.source(), "select 'tampered' as value", queryVersion.dataScope(), queryVersion.dataSourceId(), queryVersion.dataSourceVersionId(), queryVersion.dataSourceVersionDigest(), queryVersion.parameterSchemaJson(), queryVersion.outputSchemaJson(), queryVersion.maxRows(), queryVersion.queryTimeoutSeconds(), queryVersion.contentDigest(), queryVersion.status(), queryVersion.audit(), queryVersion.createdAt(), null, true, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), (new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null)).contentDigest())).isInstanceOf(IllegalArgumentException.class);

        ExchangeTemplateVersion templateVersion = draftTemplateVersion(null);
        assertThatThrownBy(() -> new ExchangeTemplateVersion(
                templateVersion.versionId(),
                templateVersion.templateId(),
                templateVersion.versionNo(),
                templateVersion.source(),
                templateVersion.processingMode(),
                templateVersion.templateFileCode(),
                templateVersion.queryVersionId(),
                templateVersion.importHandlerCode(),
                templateVersion.importCommitMode(),
                templateVersion.importExecutionMode(),
                "{\"sheet\":\"Tampered\"}",
                templateVersion.maxRows(),
                templateVersion.timeoutSeconds(),
                templateVersion.contentDigest(),
                templateVersion.status(),
                templateVersion.audit(),
                templateVersion.createdAt()
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contentDigestDistinguishesEmbeddedNulFieldBoundaries() {
        String left = ExchangeContentDigest.sha256("a\0b", "c");
        String right = ExchangeContentDigest.sha256("a", "b\0c");

        assertThat(left).isNotEqualTo(right);
    }

    @Test
    void contentDigestDistinguishesNullFromLiteralNullSentinel() {
        ExchangeTemplateVersion nullValue = draftTemplateVersion(null);
        ExchangeTemplateVersion literalValue = draftTemplateVersion("<null>");

        assertThat(nullValue.contentDigest()).isNotEqualTo(literalValue.contentDigest());
    }

    @Test
    void contentDigestIsDeterministicAndExcludesVersionLifecycleMetadata() {
        ExchangeQueryVersion first = draftQuery(7001L);
        ExchangeQueryVersion sameContent = ExchangeQueryVersion.draft(32L, 3L, 2, ExchangeConfigSource.ONLINE, first.sql(), first.dataScope(), first.dataSourceId(), first.dataSourceVersionId(), first.dataSourceVersionDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), first.parameterSchemaJson(), first.outputSchemaJson(), first.maxRows(), first.queryTimeoutSeconds(), 8001L, NOW.plusSeconds(10));

        assertThat(sameContent.contentDigest()).isEqualTo(first.contentDigest());
        assertThat(first.submit(7002L, NOW.plusSeconds(1)).contentDigest())
                .isEqualTo(first.contentDigest());
    }

    @Test
    void securityContractChangesQueryContentDigestWithoutChangingLegacyDigestCompatibility() {
        ExchangeQueryVersion legacy = draftQuery(7001L);
        QuerySecurityScopeContract firstContract = contract(1);
        QuerySecurityScopeContract secondContract = contract(2);
        ExchangeQueryVersion first = draftQuery(7001L, firstContract);
        ExchangeQueryVersion second = draftQuery(7001L, secondContract);

        assertThat(first.contentDigest()).isNotEqualTo(second.contentDigest());
        assertThat(first.contentDigest()).isNotEqualTo(legacy.contentDigest());
        assertThat(new ExchangeQueryVersion(legacy.versionId(), legacy.queryId(), legacy.versionNo(), legacy.source(), legacy.sql(), legacy.dataScope(), legacy.dataSourceId(), legacy.dataSourceVersionId(), legacy.dataSourceVersionDigest(), legacy.parameterSchemaJson(), legacy.outputSchemaJson(), legacy.maxRows(), legacy.queryTimeoutSeconds(), legacy.contentDigest(), legacy.status(), legacy.audit(), legacy.createdAt(), null, true, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), (new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null)).contentDigest())).isEqualTo(legacy);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"options\":{\"password\":\"raw\"}}",
            "{\"pwd\":\"raw\"}",
            "{\"clientSecret\":\"raw\"}",
            "{\"apiKey\":\"raw\"}",
            "{\"host\":{\"value\":\"db.internal\"}}",
            "{\"host\":\"db.internal\",\"arbitrary\":true}"
    })
    void connectionConfigUsesAStructuredWhitelist(String connectionConfigJson) {
        assertThatThrownBy(() -> draftDataSourceVersion(connectionConfigJson, "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connectionConfigJson");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"unknown\":1}",
            "{\"password\":\"raw\"}",
            "{\"clientSecret\":\"raw\"}",
            "{\"maxPoolSize\":{\"value\":4}}",
            "{\"fetchSize\":\"1000\"}",
            "{\"schemas\":\"reporting\"}",
            "{\"tables\":[1]}",
            "{\"views\":[{\"name\":\"active_record\"}]}",
            "{\"functions\":[\"\"]}",
            "{\"tables\":[\"reporting;drop table record\"]}"
    })
    void resourcePolicyUsesAStructuredWhitelist(String resourcePolicyJson) {
        assertThatThrownBy(() -> draftDataSourceVersion("{}", resourcePolicyJson))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("resourcePolicyJson");
    }

    @Test
    void whitelistedConnectionAndResourcePolicyValuesAreAccepted() {
        ExchangeDataSourceVersion version = draftDataSourceVersion(
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\","
                        + "\"sslMode\":\"REQUIRE\"}",
                "{\"maxPoolSize\":4,\"connectionTimeout\":30000,"
                        + "\"statementTimeout\":60000,\"lockTimeout\":5000,\"fetchSize\":1000,"
                        + "\"schemas\":[\"reporting\"],"
                        + "\"tables\":[\"record_export\",\"reporting.invoice\"],"
                        + "\"views\":[\"active_record\"],"
                        + "\"functions\":[\"date_trunc\",\"reporting.mask_name\"]}"
        );

        assertThat(version.connectionConfigJson()).contains("\"host\":\"db.internal\"");
        assertThat(version.resourcePolicyJson()).contains("\"maxPoolSize\":4");
        assertThat(version.resourcePolicyJson()).contains("\"schemas\":[\"reporting\"]");
        assertThat(version.resourcePolicyJson()).contains("\"tables\":[\"record_export\",\"reporting.invoice\"]");
        assertThat(version.resourcePolicyJson()).contains("\"views\":[\"active_record\"]");
        assertThat(version.resourcePolicyJson()).contains("\"functions\":[\"date_trunc\",\"reporting.mask_name\"]");
    }

    @Test
    void encryptedCredentialEnvelopeIsExclusiveRedactedAndDigestBound() throws Exception {
        EncryptedCredentialEnvelope envelope = new EncryptedCredentialEnvelope(
                "ciphertext-material-v1",
                "initialization-vector-v1",
                "key-v1"
        );
        ExchangeDataSourceVersion first = encryptedDataSourceVersion(23L, envelope);
        ExchangeDataSourceVersion rotated = encryptedDataSourceVersion(
                24L,
                new EncryptedCredentialEnvelope(
                        "ciphertext-material-v2",
                        "initialization-vector-v2",
                        "key-v2"
                )
        );

        assertThat(first.credentialEnvelope()).isEqualTo(envelope);
        assertThat(first.contentDigest()).isNotEqualTo(rotated.contentDigest());
        assertThat(first.toString())
                .doesNotContain("ciphertext-material-v1", "initialization-vector-v1");
        assertThat(envelope.toString())
                .doesNotContain("ciphertext-material-v1", "initialization-vector-v1");
        assertThat(new tools.jackson.databind.json.JsonMapper().writeValueAsString(envelope))
                .doesNotContain("ciphertext-material-v1", "initialization-vector-v1");
        assertThatThrownBy(() -> ExchangeDataSourceVersion.draft(
                25L,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-ref",
                envelope,
                "{}",
                "{}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExchangeDataSourceVersion.draft(
                26L,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,
                null,
                null,
                "{}",
                "{}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW
        )).isInstanceOf(IllegalArgumentException.class);
    }

    private ExchangeDataSourceVersion draftDataSourceVersion() {
        return draftDataSourceVersion(
                "{\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}"
        );
    }

    private ExchangeDataSourceVersion draftDataSourceVersion(
            String connectionConfigJson,
            String resourcePolicyJson
    ) {
        return ExchangeDataSourceVersion.draft(
                21L,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                connectionConfigJson,
                resourcePolicyJson,
                TenantIsolationMode.DATABASE_POLICY,
                7001L,
                NOW
        );
    }

    private ExchangeDataSourceVersion encryptedDataSourceVersion(
            Long versionId,
            EncryptedCredentialEnvelope envelope
    ) {
        return ExchangeDataSourceVersion.draft(
                versionId,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,
                null,
                envelope,
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW
        );
    }

    private ExchangeTemplateVersion draftTemplateVersion(String templateFileCode) {
        return ExchangeTemplateVersion.draft(
                41L,
                4L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                templateFileCode,
                null,
                "record-import",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheet\":\"Records\"}",
                100_000,
                300,
                7001L,
                NOW
        );
    }

    private ExchangeQueryVersion draftQuery(Long creatorId) {
        return ExchangeQueryVersion.draft(31L, 2L, 1, ExchangeConfigSource.ONLINE, "select 1 as value", QueryDataScope.TENANT, 1L, 21L, DATA_SOURCE_DIGEST, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "{\"columns\":[\"value\"]}", 10_000, 60, creatorId, NOW);
    }

    private ExchangeQueryVersion draftQuery(Long creatorId, QuerySecurityScopeContract contract) {
        return ExchangeQueryVersion.draft(
                31L, 2L, 1, ExchangeConfigSource.ONLINE, "select 1 as value", QueryDataScope.TENANT,
                1L, 21L, DATA_SOURCE_DIGEST, contract, "{\"type\":\"object\"}",
                "{\"columns\":[\"value\"]}", 10_000, 60, creatorId, NOW
        );
    }

    private static QuerySecurityScopeContract contract(int contractVersion) {
        return new QuerySecurityScopeContract(
                "record:record", contractVersion, QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"),
                ExchangeContentDigest.sha256("policy"), Set.of("app.tenant_id"), null
        );
    }
}
