package io.saasforge.bi.application.dataset;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiDatasetValidatorTest {

    private static final Instant NOW = Instant.parse("2026-08-11T07:00:00Z");
    private static final String QUERY_DIGEST = "a".repeat(64);
    private static final String SOURCE_DIGEST = "b".repeat(64);
    private static final String CONTRACT_DIGEST = "c".repeat(64);
    private BiDatasetValidator validator;

    @BeforeEach
    void setUp() {
        validator = new BiDatasetValidator(
                new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void requiredDuplicateAndMissingOrdinaryParametersAreReportedTogether() {
        BiPublishedQuery query = queryWithSchema(
                "{\"type\":\"object\",\"properties\":{"
                        + "\"from\":{\"type\":\"string\",\"format\":\"date\"},"
                        + "\"to\":{\"type\":\"string\",\"format\":\"date\"},"
                        + "\"__tenantId\":{\"type\":\"integer\"}},"
                        + "\"required\":[\"from\",\"to\",\"__tenantId\"]}");
        BiDatasetVersion legacy = mock(BiDatasetVersion.class);
        when(legacy.parameterSchemaSnapshot()).thenReturn(query.parameterSchemaSnapshot());
        when(legacy.parameterBindings()).thenReturn(List.of(
                fixed("from", LocalDate.parse("2026-01-01")),
                fixed("from", LocalDate.parse("2026-01-02"))));
        stubDefinition(legacy, query);

        BiValidationResult result = validator.validate(legacy, query);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DATASET_PARAMETER_DUPLICATE", "BI_DATASET_PARAMETER_MISSING");
    }

    @Test
    void systemParametersAreExcludedButUndeclaredAndWrongTypesFail() {
        BiDatasetVersion draft = draft(query(), List.of(
                fixed("from", LocalDate.parse("2026-01-01")),
                DatasetParameterBinding.viewerFilter(
                        "region", "region", false,
                        new BiScalar(BiScalarType.INTEGER, 7L)),
                DatasetParameterBinding.fixed(
                        "extra", false, new BiScalar(BiScalarType.STRING, "x"))));

        BiValidationResult result = validator.validate(draft, query());

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DATASET_PARAMETER_UNDECLARED",
                        "BI_DATASET_PARAMETER_TYPE_MISMATCH")
                .doesNotContain("BI_DATASET_PARAMETER_MISSING");
    }

    @Test
    void nullRequiredAndViewerFilterDefaultsFollowExactSchemaTypes() {
        BiDatasetVersion draft = draft(query(), List.of(
                DatasetParameterBinding.fixed(
                        "from", true, new BiScalar(BiScalarType.NULL, null)),
                DatasetParameterBinding.viewerFilter(
                        "region", "region", false,
                        new BiScalar(BiScalarType.STRING, "HK"))));

        BiValidationResult result = validator.validate(draft, query());

        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DATASET_PARAMETER_TYPE_MISMATCH");

        BiDatasetVersion optionalNullDefault = draft(query(), List.of(
                fixed("from", LocalDate.parse("2026-01-01")),
                DatasetParameterBinding.viewerFilter(
                        "region", "region", false,
                        new BiScalar(BiScalarType.NULL, null))));

        assertThat(validator.validate(optionalNullDefault, query()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_DATASET_PARAMETER_TYPE_MISMATCH");
    }

    @Test
    void malformedUnsupportedAndOversizedSchemasFailClosed() {
        BiPublishedQuery malformed = queryWithSchema("[]");
        BiValidationResult malformedResult = validator.validate(
                draft(malformed, List.of()), malformed);
        assertThat(malformedResult.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DATASET_SCHEMA_INVALID");

        BiPublishedQuery brokenJson = queryWithSchema("{");
        assertThat(validator.validate(draft(brokenJson, List.of()), brokenJson).issues())
                .extracting(BiValidationIssue::code).contains("BI_DATASET_SCHEMA_INVALID");

        BiPublishedQuery unsupported = queryWithSchema(
                "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"array\"}}}");
        assertThat(validator.validate(draft(unsupported, List.of()), unsupported).issues())
                .extracting(BiValidationIssue::code).contains("BI_DATASET_SCHEMA_INVALID");

        BiPublishedQuery malformedFormat = queryWithSchema(
                "{\"type\":\"object\",\"properties\":{"
                        + "\"x\":{\"type\":\"string\",\"format\":{}}}}");
        assertThat(validator.validate(
                draft(malformedFormat, List.of()), malformedFormat).issues())
                .extracting(BiValidationIssue::code).contains("BI_DATASET_SCHEMA_INVALID");

        StringBuilder properties = new StringBuilder();
        for (int i = 0; i < 65; i++) {
            if (i > 0) {
                properties.append(',');
            }
            properties.append("\"p").append(i).append("\":{\"type\":\"string\"}");
        }
        BiPublishedQuery oversized = queryWithSchema(
                "{\"type\":\"object\",\"properties\":{" + properties + "}}");
        assertThat(validator.validate(draft(oversized, List.of()), oversized).issues())
                .extracting(BiValidationIssue::code).contains("BI_DATASET_SCHEMA_INVALID");
    }

    @Test
    void duplicateUnknownDeepAndUnimplementedSchemaMetadataFailClosed() {
        List<BiPublishedQuery> invalid = List.of(
                queryWithSchemas(
                        "{\"type\":\"object\",\"type\":\"object\"}", outputSchema()),
                queryWithSchemas(
                        "{\"type\":\"object\",\"additionalProperties\":false}",
                        outputSchema()),
                queryWithSchemas(
                        "{\"type\":\"object\",\"properties\":{\"region\":{"
                                + "\"type\":\"string\",\"default\":\"HK\"}}}",
                        outputSchema()),
                queryWithSchemas(
                        "{\"type\":\"object\",\"properties\":{\"region\":{"
                                + "\"type\":\"string\",\"nullable\":true}}}",
                        outputSchema()),
                queryWithSchemas(schema(),
                        "[{\"name\":\"value\",\"type\":\"integer\","
                                + "\"label\":\"Value\"}]"),
                queryWithSchemas(schema(),
                        "[{\"name\":\"value\",\"type\":\"time\"}]"),
                queryWithSchemas(schema(),
                        "[{\"name\":\"value\",\"type\":\"integer\"},"
                                + "{\"name\":\"value\",\"type\":\"integer\"}]"),
                queryWithSchemas(schema(),
                        "[{\"name\":\"value\",\"type\":\"integer\","
                                + "\"sensitive\":true}]"),
                queryWithSchemas(
                        "{\"type\":\"object\",\"properties\":{\"x\":{"
                                + "\"type\":\"string\",\"format\":\"date\","
                                + "\"nested\":{\"a\":{\"b\":{\"c\":{\"d\":{"
                                + "\"e\":{\"f\":{\"g\":{}}}}}}}}}}}}",
                        outputSchema())
        );

        assertThat(invalid).allSatisfy(query ->
                assertThat(validator.validate(draft(query, List.of()), query).issues())
                        .extracting(BiValidationIssue::code)
                        .contains("BI_DATASET_SCHEMA_INVALID"));
    }

    @Test
    void schemaTextAndNamesAreBoundedAndOutputMustBeNonEmptyBiScalars() {
        String longName = "p".repeat(129);
        String longSource = "{\"type\":\"object\",\"properties\":{},\"padding\":\""
                + "x".repeat(65_500) + "\"}";
        List<BiPublishedQuery> invalid = List.of(
                queryWithSchemas(longSource, outputSchema()),
                queryWithSchemas(
                        "{\"type\":\"object\",\"properties\":{\"" + longName
                                + "\":{\"type\":\"string\"}}}", outputSchema()),
                queryWithSchemas(schema(), "[]"),
                queryWithSchemas(schema(),
                        "[{\"name\":\"value\",\"type\":\"object\"}]")
        );

        assertThat(invalid).allSatisfy(query ->
                assertThat(validator.validate(draft(query, List.of()), query).issues())
                        .extracting(BiValidationIssue::code)
                        .contains("BI_DATASET_SCHEMA_INVALID"));
    }

    @Test
    void snapshotIdentityDigestSecurityAndLimitsMustExactlyMatchCatalog() {
        BiDatasetVersion draft = draft(query(), List.of(
                fixed("from", LocalDate.parse("2026-01-01")),
                DatasetParameterBinding.viewerFilter("region", "region", false, null)));
        BiPublishedQuery changed = new BiPublishedQuery(query().queryId(), query().queryCode(), query().queryVersionId(), 1, "d".repeat(64), query().dataSourceId(), query().dataSourceVersionId(), query().dataSourceVersionDigest(), query().parameterSchemaSnapshot(), query().outputSchemaSnapshot(), 99, 9, "order:customer", BiDataScopeEnforcement.DATABASE_POLICY, "e".repeat(64));

        BiValidationResult result = validator.validate(draft, changed);

        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DEPENDENCY_CHANGED", "BI_DATASET_LIMIT_INVALID");
        assertThat(result.issues()).allSatisfy(issue ->
                assertThat(issue.message()).doesNotContain("select", schema()));
    }

    @Test
    void exactLimitAndTtlEdgesAreValidAndResultCarriesDigestTimeAndNoIssues() {
        BiPublishedQuery query = query();
        BiDatasetVersion lower = BiDatasetVersion.draft(
                11L, 1L, 10L, 1, query, List.of(
                        fixed("from", LocalDate.parse("2026-01-01")),
                        DatasetParameterBinding.viewerFilter("region", "region", false, null)),
                1, 1, 60, 7L, NOW.minusSeconds(1));
        BiDatasetVersion upper = BiDatasetVersion.draft(
                12L, 1L, 10L, 2, query, lower.parameterBindings(),
                query.maxRows(), query.queryTimeoutSeconds(), 300, 7L, NOW.minusSeconds(1));

        BiValidationResult lowerResult = validator.validate(lower, query);
        BiValidationResult upperResult = validator.validate(upper, query);

        assertThat(lowerResult.valid()).isTrue();
        assertThat(lowerResult.validatedDigest()).isEqualTo(lower.contentDigest());
        assertThat(lowerResult.validatedAt()).isEqualTo(NOW);
        assertThat(lowerResult.issues()).isEmpty();
        assertThat(upperResult.valid()).isTrue();
    }

    private static void stubDefinition(BiDatasetVersion version, BiPublishedQuery query) {
        when(version.exchangeQueryId()).thenReturn(query.queryId());
        when(version.exchangeQueryVersionId()).thenReturn(query.queryVersionId());
        when(version.exchangeQueryDigest()).thenReturn(query.queryVersionDigest());
        when(version.exchangeDataSourceId()).thenReturn(query.dataSourceId());
        when(version.exchangeDataSourceVersionId()).thenReturn(query.dataSourceVersionId());
        when(version.exchangeDataSourceDigest()).thenReturn(query.dataSourceVersionDigest());
        when(version.outputSchemaSnapshot()).thenReturn(query.outputSchemaSnapshot());
        when(version.dataScopeResourceCode()).thenReturn(query.dataScopeResourceCode());
        when(version.dataScopeEnforcement()).thenReturn(query.dataScopeEnforcement());
        when(version.querySecurityScopeContractDigest())
                .thenReturn(query.securityScopeContractDigest());
        when(version.maxRows()).thenReturn(100);
        when(version.queryTimeoutSeconds()).thenReturn(10);
        when(version.cacheTtlSeconds()).thenReturn(180);
        when(version.contentDigest()).thenReturn("f".repeat(64));
    }

    private static BiDatasetVersion draft(
            BiPublishedQuery query,
            List<DatasetParameterBinding> bindings
    ) {
        return BiDatasetVersion.draft(
                11L, 1L, 10L, 1, query, bindings, 100, 10, 180, 7L,
                NOW.minusSeconds(1));
    }

    private static DatasetParameterBinding fixed(String name, LocalDate value) {
        return DatasetParameterBinding.fixed(
                name, true, new BiScalar(BiScalarType.DATE, value));
    }

    private static BiPublishedQuery queryWithSchema(String schema) {
        BiPublishedQuery query = query();
        return queryWithSchemas(schema, query.outputSchemaSnapshot());
    }

    private static BiPublishedQuery queryWithSchemas(String parameterSchema, String outputSchema) {
        BiPublishedQuery query = query();
        return new BiPublishedQuery(query.queryId(), query.queryCode(), query.queryVersionId(), 1, query.queryVersionDigest(), query.dataSourceId(), query.dataSourceVersionId(), query.dataSourceVersionDigest(), parameterSchema, outputSchema, query.maxRows(), query.queryTimeoutSeconds(), query.dataScopeResourceCode(), query.dataScopeEnforcement(), query.securityScopeContractDigest());
    }

    private static BiPublishedQuery query() {
        return new BiPublishedQuery(21L, "REPORTING_QUERY", 22L, 1, QUERY_DIGEST, 31L, 32L, SOURCE_DIGEST, schema(), outputSchema(), 1_000, 30, "order:order", BiDataScopeEnforcement.SQL_GUARD, CONTRACT_DIGEST);
    }

    private static String schema() {
        return "{\"type\":\"object\",\"properties\":{"
                + "\"from\":{\"type\":\"string\",\"format\":\"date\"},"
                + "\"region\":{\"type\":\"string\"},"
                + "\"__tenantId\":{\"type\":\"integer\"}},"
                + "\"required\":[\"from\",\"__tenantId\"]}";
    }

    private static String outputSchema() {
        return "[{\"name\":\"value\",\"type\":\"integer\"}]";
    }
}
