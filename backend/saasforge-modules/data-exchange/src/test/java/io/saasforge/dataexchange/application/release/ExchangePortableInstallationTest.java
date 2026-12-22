package io.saasforge.dataexchange.application.release;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangePortableInstallationTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final Instant now = Instant.parse("2026-10-04T04:00:00Z");
    private final String policy = """
            {"maxPoolSize":11,"connectionTimeout":12,"statementTimeout":13,"lockTimeout":14,"fetchSize":15,
             "schemas":["public"],"tables":["public.entries"],"views":["public.current_entries"],"functions":["public.visible"]}
            """;

    @Test
    void portableDataSourcePreservesAllPoliciesWithoutNativeCredentialsOrEndpoint() throws Exception {
        var parent = ExchangeDataSource.create(81L, 11L, "LEDGER_SOURCE", MetadataScope.TENANT, 91L, now).disable(now);
        var source = source("source-secret-ciphertext");
        var first = ExchangePortableContent.dataSource(parent, source);
        var second = ExchangePortableContent.dataSource(parent, source("different-secret-ciphertext"));
        assertThat(source.contentDigest()).isNotEqualTo(source("different-secret-ciphertext").contentDigest());
        assertThat(first).isEqualTo(second);
        assertThat(first.parent().enabled()).isFalse();
        assertThat(first.sourceRevision()).isEqualTo(3);
        assertThat(first.source()).isEqualTo(ExchangeConfigSource.ONLINE);
        assertThat(first.tenantIsolationMode()).isEqualTo(TenantIsolationMode.TENANT_DEDICATED);
        assertThat(json.readTree(first.resourcePolicyJson())).isEqualTo(json.readTree(policy));
        String encoded = json.writeValueAsString(first);
        assertThat(encoded).doesNotContain("source-secret", "source-host", "source-database", "81", "91",
                "credential", "configRef", "connectionConfig", "createdBy", "updatedBy", "contentDigest", "versionId");
        assertThat(json.readValue(encoded, ExchangePortableContent.DataSource.class)).isEqualTo(first);
        assertThatThrownBy(() -> json.readValue(encoded.substring(0, encoded.length() - 1)
                + ",\"configRef\":\"source-secret\"}", ExchangePortableContent.DataSource.class)).isInstanceOf(Exception.class);
    }

    @Test
    void queryCarriesExplicitPlatformDataScopeAndExactDependencyOwnerWithFullBudgets() throws Exception {
        var reference = new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", "APP", null, "LEDGER_SOURCE", 3);
        var query = new ExchangePortableContent.Query(new ExchangePortableContent.Parent("LEDGER_QUERY", false), 7,
                ExchangeConfigSource.CODE, "select amount from public.entries", QueryDataScope.PLATFORM,
                "{}", "[{\"name\":\"amount\",\"type\":\"NUMBER\"}]", null, reference, 13579, 73);
        assertThat(query.dataSource()).isEqualTo(reference);
        assertThat(query.securityContract()).isNull();
        assertThat(query.maxRows()).isEqualTo(13579);
        assertThat(query.timeoutSeconds()).isEqualTo(73);
        assertThat(json.readValue(json.writeValueAsString(query), ExchangePortableContent.Query.class)).isEqualTo(query);
        assertThatThrownBy(() -> new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", "APP", "tenant-a", "LEDGER_SOURCE", 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", "TENANT", null, "LEDGER_SOURCE", 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExchangePortableContent.Query(query.parent(), 7, query.source(), query.sql(),
                QueryDataScope.TENANT, "{}", "[]", null, reference, query.maxRows(), query.timeoutSeconds()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void platformQueryCandidateHasNoInventedTenantSecurityContract() {
        var sealed = ExchangeQueryVersion.draft(211L, 201L, 7, ExchangeConfigSource.CODE,
                "select amount from public.entries", QueryDataScope.PLATFORM, 101L, 111L, "a".repeat(64), null,
                "{}", "[]", 13579, 73, 701L, now).seal();
        assertThat(sealed.securityScopeContract()).isNull();
        assertThat(sealed.securityScopeContractDigest()).isNull();
        assertThat(sealed.isExecutableWhenPinned()).isFalse();
        assertThat(sealed.audit().submittedBy()).isNull();
        assertThat(sealed.audit().approvedBy()).isNull();
    }

    @Test
    void templateCarriesDirectionHandlerCommitExecutionAndWorkbookLogicalAttachment() throws Exception {
        var template = new ExchangePortableContent.Template(new ExchangePortableContent.Parent("ENTRY_IMPORT", true), 8,
                ExchangeDirection.IMPORT, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.STRICT_TEMPLATE,
                "workbook", null, "REGISTERED_ENTRY_HANDLER", ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION, "{\"sheetName\":\"Entries\",\"headers\":[\"amount\"]}", 23456, 83);
        assertThat(template.attachmentLogicalKey()).isEqualTo("workbook");
        assertThat(template.importHandlerCode()).isEqualTo("REGISTERED_ENTRY_HANDLER");
        assertThat(template.maxRows()).isEqualTo(23456);
        assertThat(template.timeoutSeconds()).isEqualTo(83);
        assertThat(json.readValue(json.writeValueAsString(template), ExchangePortableContent.Template.class)).isEqualTo(template);
        assertThat(json.writeValueAsString(template)).doesNotContain("templateFileCode", "versionId", "queryVersionId");
        assertThatThrownBy(() -> new ExchangePortableContent.DataSource(template.parent(), 1, ExchangeConfigSource.ONLINE,
                "POSTGRESQL", TenantIsolationMode.TENANT_DEDICATED, "{\"password\":\"secret\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ExchangeDataSourceVersion source(String ciphertext) {
        return ExchangeDataSourceVersion.draft(82L, 81L, 3, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB, null, new EncryptedCredentialEnvelope(ciphertext, "source-iv", "source-key"),
                "{\"host\":\"source-host\",\"port\":5432,\"database\":\"source-database\",\"sslMode\":\"VERIFY_FULL\"}",
                policy, TenantIsolationMode.TENANT_DEDICATED, 701L, now);
    }
}
