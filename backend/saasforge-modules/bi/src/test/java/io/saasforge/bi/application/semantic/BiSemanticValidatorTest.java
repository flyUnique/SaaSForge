package io.saasforge.bi.application.semantic;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BiSemanticValidatorTest {

    private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");
    private static final String DIGEST_A = "a".repeat(64);
    private static final String DIGEST_B = "b".repeat(64);
    private static final String DIGEST_C = "c".repeat(64);

    private BiSemanticValidator validator;

    @BeforeEach
    void setUp() {
        validator = new BiSemanticValidator(
                new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void exactOutputTypesMapCaseSensitivelyToDimensionTypes() {
        List<TypeCase> cases = List.of(
                new TypeCase("string", DimensionValueType.STRING),
                new TypeCase("boolean", DimensionValueType.BOOLEAN),
                new TypeCase("integer", DimensionValueType.INTEGER),
                new TypeCase("number", DimensionValueType.DECIMAL),
                new TypeCase("decimal", DimensionValueType.DECIMAL),
                new TypeCase("date", DimensionValueType.DATE),
                new TypeCase("datetime", DimensionValueType.DATETIME));

        for (TypeCase value : cases) {
            Fixtures fixtures = fixtures(output("value", value.schemaType()));
            BiDimensionVersion dimension = dimension(
                    fixtures.datasetVersion(), "value", value.valueType());

            assertThat(validator.validateDimension(
                    fixtures.dimension(), dimension,
                    fixtures.dataset(), fixtures.datasetVersion()).valid())
                    .as(value.schemaType()).isTrue();
        }

        Fixtures caseMismatch = fixtures(output("Value", "string"));
        BiValidationResult result = validator.validateDimension(
                caseMismatch.dimension(),
                dimension(caseMismatch.datasetVersion(), "value", DimensionValueType.STRING),
                caseMismatch.dataset(), caseMismatch.datasetVersion());
        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_SOURCE_MISSING");
    }

    @Test
    void missingDuplicateAndWrongSourceTypeFailClosed() {
        Fixtures missing = fixtures(output("other", "integer"));
        assertThat(validator.validateDimension(
                missing.dimension(),
                dimension(missing.datasetVersion(), "value", DimensionValueType.INTEGER),
                missing.dataset(), missing.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_SOURCE_MISSING");

        Fixtures duplicate = fixtures("[{\"name\":\"value\",\"type\":\"integer\"},"
                + "{\"name\":\"value\",\"type\":\"integer\"}]");
        assertThat(validator.validateDimension(
                duplicate.dimension(),
                dimension(duplicate.datasetVersion(), "value", DimensionValueType.INTEGER),
                duplicate.dataset(), duplicate.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_DATASET_SCHEMA_INVALID");

        Fixtures wrong = fixtures(output("value", "string"));
        assertThat(validator.validateDimension(
                wrong.dimension(),
                dimension(wrong.datasetVersion(), "value", DimensionValueType.INTEGER),
                wrong.dataset(), wrong.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_SOURCE_TYPE_MISMATCH");
    }

    @Test
    void offsetFreeDatetimeGetsSpecificIssueAndMalformedSchemaStillFailsClosed() {
        for (String marker : List.of(
                "LOCAL_DATETIME", "local_datetime", "Local_DateTime",
                "local-datetime", "TIMESTAMP")) {
            Fixtures local = fixtures(output("value", marker));
            BiValidationResult localResult = validator.validateDimension(
                    local.dimension(), datetime(local.datasetVersion()),
                    local.dataset(), local.datasetVersion());
            assertThat(localResult.valid()).as(marker).isFalse();
            assertThat(localResult.issues()).as(marker).extracting(BiValidationIssue::code)
                    .contains("BI_DATETIME_OFFSET_REQUIRED", "BI_DATASET_SCHEMA_INVALID");
        }

        Fixtures malformed = fixtures("{\"columns\":[]}");
        assertThat(validator.validateDimension(
                malformed.dimension(), datetime(malformed.datasetVersion()),
                malformed.dataset(), malformed.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_DATASET_SCHEMA_INVALID");
    }

    @Test
    void datasetAppOwnershipPointerEnabledStatusAndDigestAreRevalidated() {
        Fixtures fixtures = fixtures(output("value", "integer"));
        BiDimensionVersion dimension = dimension(
                fixtures.datasetVersion(), "value", DimensionValueType.INTEGER);

        BiDataset disabled = new BiDataset(
                fixtures.dataset().id(), fixtures.dataset().appId(), fixtures.dataset().code(),
                fixtures.dataset().name(), fixtures.dataset().description(),
                fixtures.dataset().currentPublishedVersionId(), false,
                fixtures.dataset().createdBy(), fixtures.dataset().updatedBy(),
                fixtures.dataset().createdAt(), fixtures.dataset().updatedAt(),
                fixtures.dataset().versionNo());
        BiDataset movedPointer = new BiDataset(
                fixtures.dataset().id(), fixtures.dataset().appId(), fixtures.dataset().code(),
                fixtures.dataset().name(), fixtures.dataset().description(), 999L, true,
                fixtures.dataset().createdBy(), fixtures.dataset().updatedBy(),
                fixtures.dataset().createdAt(), fixtures.dataset().updatedAt(),
                fixtures.dataset().versionNo());
        BiDimension wrongAppDimension = new BiDimension(
                fixtures.dimension().id(), 2L, fixtures.dimension().datasetId(),
                fixtures.dimension().code(), fixtures.dimension().name(), null, null, false,
                30L, 30L, NOW.minusSeconds(60), NOW.minusSeconds(60), 0L);

        assertThat(validator.validateDimension(
                fixtures.dimension(), dimension, disabled, fixtures.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_DATASET_CHANGED");
        assertThat(validator.validateDimension(
                fixtures.dimension(), dimension, movedPointer,
                fixtures.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_DATASET_CHANGED");
        assertThat(validator.validateDimension(
                wrongAppDimension, dimension, fixtures.dataset(),
                fixtures.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_SEMANTIC_DATASET_CHANGED");
    }

    @Test
    void timeFilterAndNumericAggregationMatrixAreValidatedAgainstSource() {
        Fixtures datetime = fixtures(output("value", "datetime"));
        assertThat(validator.validateDimension(
                datetime.dimension(), datetime(datetime.datasetVersion()),
                datetime.dataset(), datetime.datasetVersion()).valid()).isTrue();

        Fixtures integer = fixtures(output("value", "integer"));
        BiMetricVersion sum = metric(
                integer.datasetVersion(), "value", MetricAggregation.SUM,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO);
        BiMetricVersion count = metric(
                integer.datasetVersion(), "value", MetricAggregation.COUNT_DISTINCT,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO);
        assertThat(validator.validateMetric(
                integer.metric(), sum, integer.dataset(), integer.datasetVersion()).valid())
                .isTrue();
        assertThat(validator.validateMetric(
                integer.metric(), count, integer.dataset(), integer.datasetVersion()).valid())
                .isTrue();

        Fixtures string = fixtures(output("value", "string"));
        assertThat(validator.validateMetric(
                string.metric(), metric(string.datasetVersion(), "value",
                        MetricAggregation.SUM, DimensionValueType.DECIMAL,
                        MetricEmptyValuePolicy.ZERO),
                string.dataset(), string.datasetVersion()).issues())
                .extracting(BiValidationIssue::code)
                .contains("BI_METRIC_AGGREGATION_INVALID");
    }

    @Test
    void multipleIssuesAccumulateWithBoundedNonSensitiveMessagesAndSemanticDigest() {
        Fixtures fixtures = fixtures("[{\"name\":\"secret_value\","
                + "\"type\":\"string\",\"sensitive\":true}]");
        BiDimensionVersion dimension = dimension(
                fixtures.datasetVersion(), "missing", DimensionValueType.INTEGER);
        BiDataset movedDisabled = new BiDataset(
                fixtures.dataset().id(), fixtures.dataset().appId(), fixtures.dataset().code(),
                fixtures.dataset().name(), null, 999L, false, 30L, 30L,
                NOW.minusSeconds(60), NOW.minusSeconds(60), 0L);

        BiValidationResult result = validator.validateDimension(
                fixtures.dimension(), dimension, movedDisabled, fixtures.datasetVersion());

        assertThat(result.valid()).isFalse();
        assertThat(result.validatedDigest()).isEqualTo(dimension.contentDigest());
        assertThat(result.validatedAt()).isEqualTo(NOW);
        assertThat(result.issues()).hasSizeGreaterThan(1).hasSizeLessThanOrEqualTo(100);
        assertThat(result.issues()).allSatisfy(issue -> {
            assertThat(issue.message()).hasSizeLessThanOrEqualTo(160);
            assertThat(issue.message()).doesNotContain("secret_value", "missing");
        });
    }

    private static Fixtures fixtures(String outputSchema) {
        BiDatasetVersion datasetVersion = publishedDataset(outputSchema);
        Instant created = NOW.minusSeconds(60);
        BiDataset dataset = new BiDataset(
                20L, 1L, "DATA", "Data", null, datasetVersion.versionId(), true,
                30L, 30L, created, created, 0L);
        BiDimension dimension = BiDimension.create(
                10L, 1L, dataset.id(), "VALUE", "Value", null, 30L, created);
        BiMetric metric = BiMetric.create(
                11L, 1L, dataset.id(), "TOTAL", "Total", null, 30L, created);
        return new Fixtures(dataset, datasetVersion, dimension, metric);
    }

    private static BiDatasetVersion publishedDataset(String outputSchema) {
        BiPublishedQuery query = new BiPublishedQuery(70L, "semantic_test", 71L, 1, DIGEST_A, 72L, 73L, DIGEST_B, "{\"type\":\"object\",\"properties\":{}}", outputSchema, 1000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, DIGEST_C);
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query, List.of(), 100, 10, 180,
                30L, NOW.minusSeconds(60));
        BiValidationResult validation = new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.minusSeconds(40));
        return draft.withValidation(validation, 7L, NOW.minusSeconds(40))
                .publish(31L, NOW.minusSeconds(20));
    }

    private static BiDimensionVersion dimension(
            BiDatasetVersion dataset,
            String sourceColumn,
            DimensionValueType type
    ) {
        boolean time = type == DimensionValueType.DATE || type == DimensionValueType.DATETIME;
        return BiDimensionVersion.draft(
                100L, 1L, 10L, 1, 20L, dataset.versionId(), sourceColumn, type,
                time ? DimensionSemanticType.TIME : DimensionSemanticType.CATEGORY,
                time ? List.of(TimeGranularity.DAY) : List.of(),
                type == DimensionValueType.DATETIME ? "Asia/Hong_Kong" : null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                null, null, null, 30L, NOW.minusSeconds(10));
    }

    private static BiDimensionVersion datetime(BiDatasetVersion dataset) {
        return dimension(dataset, "value", DimensionValueType.DATETIME);
    }

    private static BiMetricVersion metric(
            BiDatasetVersion dataset,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
        return BiMetricVersion.draft(
                110L, 1L, 11L, 1, 20L, dataset.versionId(), sourceColumn,
                aggregation, resultType, null, null, emptyValuePolicy,
                30L, NOW.minusSeconds(10));
    }

    private static String output(String name, String type) {
        return "[{\"name\":\"" + name + "\",\"type\":\"" + type + "\"}]";
    }

    private record TypeCase(String schemaType, DimensionValueType valueType) {
    }

    private record Fixtures(
            BiDataset dataset,
            BiDatasetVersion datasetVersion,
            BiDimension dimension,
            BiMetric metric
    ) {
    }
}
