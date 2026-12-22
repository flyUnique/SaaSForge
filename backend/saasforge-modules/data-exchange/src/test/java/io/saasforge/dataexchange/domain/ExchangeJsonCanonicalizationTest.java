package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeJsonCanonicalizationTest {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");
    private static final String DATA_SOURCE_DIGEST =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void semanticallyEquivalentJsonHasCanonicalContentAndStableDigest() {
        ExchangeDataSourceVersion firstDataSource = draftDataSource(
                21L,
                "{\"host\":\"db\",\"port\":5432,\"database\":\"reporting\",\"sslMode\":\"REQUIRE\"}",
                "{\"fetchSize\":1000,\"maxPoolSize\":4}"
        );
        ExchangeDataSourceVersion sameDataSource = draftDataSource(
                22L,
                " { \"sslMode\" : \"REQUIRE\", \"database\" : \"reporting\","
                        + " \"port\" : 5432, \"host\" : \"db\" } ",
                "{\"maxPoolSize\":4,\"fetchSize\":1000}"
        );
        ExchangeQueryVersion firstQuery = draftQuery(
                31L,
                "{\"type\":\"object\",\"properties\":{\"tenantId\":{\"type\":\"string\"}}}",
                "[{\"name\":\"recordNo\",\"type\":\"string\"}]"
        );
        ExchangeQueryVersion sameQuery = draftQuery(
                32L,
                " { \"properties\" : { \"tenantId\" : { \"type\" : \"string\" } }, \"type\" : \"object\" } ",
                "[ { \"type\" : \"string\", \"name\" : \"recordNo\" } ]"
        );
        ExchangeTemplateVersion firstTemplate = draftTemplate(
                41L,
                "{\"sheet\":{\"name\":\"Records\",\"index\":0},\"columns\":[\"recordNo\"]}"
        );
        ExchangeTemplateVersion sameTemplate = draftTemplate(
                42L,
                " { \"columns\" : [ \"recordNo\" ], \"sheet\" : { \"index\" : 0, \"name\" : \"Records\" } } "
        );

        assertThat(sameDataSource.connectionConfigJson()).isEqualTo(firstDataSource.connectionConfigJson());
        assertThat(sameDataSource.resourcePolicyJson()).isEqualTo(firstDataSource.resourcePolicyJson());
        assertThat(sameDataSource.contentDigest()).isEqualTo(firstDataSource.contentDigest());
        assertThat(sameQuery.parameterSchemaJson()).isEqualTo(firstQuery.parameterSchemaJson());
        assertThat(sameQuery.outputSchemaJson()).isEqualTo(firstQuery.outputSchemaJson());
        assertThat(sameQuery.contentDigest()).isEqualTo(firstQuery.contentDigest());
        assertThat(sameTemplate.definitionJson()).isEqualTo(firstTemplate.definitionJson());
        assertThat(sameTemplate.contentDigest()).isEqualTo(firstTemplate.contentDigest());
    }

    @Test
    void nestedObjectKeysAreSortedWhileArrayOrderIsPreserved() {
        ExchangeTemplateVersion ordered = draftTemplate(
                41L,
                "{\"nested\":{\"z\":1,\"a\":2},\"columns\":[\"a\",\"b\"]}"
        );
        ExchangeTemplateVersion reversedArray = draftTemplate(
                42L,
                "{\"columns\":[\"b\",\"a\"],\"nested\":{\"a\":2,\"z\":1}}"
        );

        assertThat(ordered.definitionJson())
                .isEqualTo("{\"columns\":[\"a\",\"b\"],\"nested\":{\"a\":2,\"z\":1}}");
        assertThat(reversedArray.definitionJson())
                .isEqualTo("{\"columns\":[\"b\",\"a\"],\"nested\":{\"a\":2,\"z\":1}}");
        assertThat(reversedArray.contentDigest()).isNotEqualTo(ordered.contentDigest());
    }

    @Test
    void invalidJsonIsRejectedAtEveryConfigurationDomainEntry() {
        assertThatThrownBy(() -> draftDataSource(21L, "{invalid", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connectionConfigJson must be valid JSON");
        assertThatThrownBy(() -> draftQuery(31L, "{invalid", "[]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameterSchemaJson must be valid JSON");
        assertThatThrownBy(() -> draftTemplate(41L, "{invalid"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("definitionJson must be valid JSON");
    }

    @Test
    void trailingTokensAreRejectedInsteadOfSilentlyDiscarded() {
        assertThatThrownBy(() -> draftDataSource(21L, "{} trailing", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connectionConfigJson must be valid JSON");
        assertThatThrownBy(() -> draftTemplate(41L, "{} {}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("definitionJson must be valid JSON");
    }

    @Test
    void highPrecisionAndLargeExponentNumbersRemainExactJsonNumbers() {
        String highPrecision = ExchangeJsonCanonicalizer.canonicalObject(
                "{\"value\":12345678901234567890.123456789012345678901234567890}",
                "definitionJson"
        );
        String largeExponent = ExchangeJsonCanonicalizer.canonicalObject(
                "{\"value\":1e309}",
                "definitionJson"
        );

        assertThat(highPrecision).isEqualTo(
                "{\"value\":12345678901234567890.12345678901234567890123456789}"
        );
        assertThat(largeExponent).isEqualTo("{\"value\":1E+309}");
        assertThat(largeExponent).doesNotContain("Infinity", "\"1E+309\"");
    }

    private ExchangeDataSourceVersion draftDataSource(
            Long versionId,
            String connectionConfigJson,
            String resourcePolicyJson
    ) {
        return ExchangeDataSourceVersion.draft(
                versionId,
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

    private ExchangeQueryVersion draftQuery(
            Long versionId,
            String parameterSchemaJson,
            String outputSchemaJson
    ) {
        return ExchangeQueryVersion.draft(versionId, 2L, 1, ExchangeConfigSource.ONLINE, "select record_no from record where tenant_id = :tenantId", QueryDataScope.TENANT, 1L, 21L, DATA_SOURCE_DIGEST, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), parameterSchemaJson, outputSchemaJson, 10_000, 60, 7001L, NOW);
    }

    private ExchangeTemplateVersion draftTemplate(Long versionId, String definitionJson) {
        return ExchangeTemplateVersion.draft(
                versionId,
                4L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                31L,
                null,
                null,
                null,
                definitionJson,
                100_000,
                300,
                7001L,
                NOW
        );
    }
}
