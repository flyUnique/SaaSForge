package io.saasforge.bi.domain.dataset;

import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiDatasetVersionTest {

    private static final Instant NOW = Instant.parse("2026-08-11T06:00:00Z");
    private static final String DIGEST_A = "a".repeat(64);
    private static final String DIGEST_B = "b".repeat(64);

    @Test
    void stableCreateIsDisabledWithoutPublishedPointer() {
        BiDataset dataset = BiDataset.create(1L, 2L, "SALES", "Sales", null, 7L, NOW);

        assertThat(dataset.enabled()).isFalse();
        assertThat(dataset.currentPublishedVersionId()).isNull();
        assertThat(dataset.versionNo()).isZero();
    }

    @Test
    void initialAndCloneDraftUseExactAuditAndClearValidation() {
        BiDatasetVersion initial = BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(fixed("from")),
                100, 10, 180, 7L, NOW);
        BiValidationResult validation = new BiValidationResult(
                true, initial.contentDigest(), List.of(), NOW.plusSeconds(1));
        BiDatasetVersion validated = initial.withValidation(validation, 7L, NOW.plusSeconds(1));

        BiDatasetVersion clone = validated.publish(8L, NOW.plusSeconds(2)).cloneDraft(
                12L, 2, 9L, NOW.plusSeconds(3));

        assertThat(initial.status()).isEqualTo(BiVersionStatus.DRAFT);
        assertThat(initial.audit().createdBy()).isEqualTo(7L);
        assertThat(clone.versionId()).isEqualTo(12L);
        assertThat(clone.revisionNo()).isEqualTo(2);
        assertThat(clone.audit().createdBy()).isEqualTo(9L);
        assertThat(clone.audit().createdAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(clone.validation()).isNull();
        assertThat(clone.contentDigest()).isEqualTo(initial.contentDigest());
        assertThat(clone.versionNo()).isZero();
    }

    @Test
    void digestIsCanonicalByParameterNameAndSensitiveToExactTypedValues() {
        DatasetParameterBinding from = fixed("from");
        DatasetParameterBinding region = DatasetParameterBinding.viewerFilter(
                "region", "region_filter", false,
                new BiScalar(BiScalarType.STRING, "HK"));

        BiDatasetVersion first = BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(region, from),
                100, 10, 180, 7L, NOW);
        BiDatasetVersion second = BiDatasetVersion.draft(
                12L, 2L, 1L, 2, query(), List.of(from, region),
                100, 10, 180, 7L, NOW);
        BiDatasetVersion changed = BiDatasetVersion.draft(
                13L, 2L, 1L, 3, query(), List.of(
                        DatasetParameterBinding.fixed("from", true,
                                new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-02-01"))),
                        region), 100, 10, 180, 7L, NOW);

        assertThat(first.parameterBindings()).extracting(DatasetParameterBinding::parameterName)
                .containsExactly("from", "region");
        assertThat(first.contentDigest()).isEqualTo(second.contentDigest());
        assertThat(changed.contentDigest()).isNotEqualTo(first.contentDigest());
    }

    @Test
    void duplicateSystemAndInvalidBindingShapesFailAtConstruction() {
        assertThatThrownBy(() -> BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(fixed("from"), fixed("from")),
                100, 10, 180, 7L, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate parameterName");
        assertThatThrownBy(() -> DatasetParameterBinding.fixed(
                "__tenantId", true, new BiScalar(BiScalarType.INTEGER, 2L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("system parameters");
        assertThatThrownBy(() -> new DatasetParameterBinding(
                "from", DatasetParameterBindingType.FIXED,
                new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")),
                "filter", true, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DatasetParameterBinding(
                "from", DatasetParameterBindingType.VIEWER_FILTER,
                null, " ", true, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitsAndPublishedOrArchivedMutationRulesAreStrict() {
        assertThatThrownBy(() -> BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(),
                1_001, 10, 180, 7L, NOW))
                .hasMessageContaining("maxRows");
        assertThatThrownBy(() -> BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(),
                100, 31, 180, 7L, NOW))
                .hasMessageContaining("queryTimeoutSeconds");
        assertThatThrownBy(() -> BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(),
                100, 10, 59, 7L, NOW))
                .hasMessageContaining("cacheTtlSeconds");
        assertThatThrownBy(() -> BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(),
                100, 10, 301, 7L, NOW))
                .hasMessageContaining("cacheTtlSeconds");

        BiDatasetVersion draft = BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(), 100, 10, 180, 7L, NOW);
        BiValidationResult validation = new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.plusSeconds(1));
        BiDatasetVersion published = draft.withValidation(validation, 7L, NOW.plusSeconds(1)).publish(8L, NOW.plusSeconds(2));

        assertThatThrownBy(() -> published.edit(
                query(), List.of(), 100, 10, 180, 9L, NOW.plusSeconds(3)))
                .hasMessageContaining("DRAFT");
        assertThatThrownBy(() -> published.archive(7L, NOW.plusSeconds(3)).edit(
                query(), List.of(), 100, 10, 180, 9L, NOW.plusSeconds(4)))
                .hasMessageContaining("DRAFT");
    }

    @Test
    void editsClearValidationAndPublicationRequiresMatchingSuccessfulValidation() {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(), 100, 10, 180, 7L, NOW);
        BiValidationResult validation = new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.plusSeconds(1));
        BiDatasetVersion validated = draft.withValidation(validation, 7L, NOW.plusSeconds(1));

        BiDatasetVersion edited = validated.edit(
                query(), List.of(), 99, 10, 180, 8L, NOW.plusSeconds(2));

        assertThat(edited.validation()).isNull();
        assertThat(edited.contentDigest()).isNotEqualTo(validated.contentDigest());
        assertThatThrownBy(() -> edited.publish(8L, NOW.plusSeconds(3)))
                .hasMessageContaining("successful validation");
        assertThatThrownBy(() -> draft.withValidation(new BiValidationResult(
                true, DIGEST_B, List.of(), NOW.plusSeconds(1)), 7L, NOW.plusSeconds(1)))
                .hasMessageContaining("validatedDigest");
    }

    @Test
    void lifecycleAuditTimeNeverMovesBackward() {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                11L, 2L, 1L, 1, query(), List.of(), 100, 10, 180, 7L, NOW);
        BiValidationResult validation = new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.plusSeconds(2));
        BiDatasetVersion validated = draft.withValidation(validation, 7L, NOW.plusSeconds(2));
        BiDatasetVersion published = validated.publish(8L, NOW.plusSeconds(3));

        assertThatThrownBy(() -> draft.edit(
                query(), List.of(), 99, 10, 180, 8L, NOW.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");
        assertThatThrownBy(() -> validated.withValidation(validation, 7L, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");
        assertThatThrownBy(() -> validated.publish(8L, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");
        assertThatThrownBy(() -> published.archive(7L, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");
    }

    private static DatasetParameterBinding fixed(String name) {
        return DatasetParameterBinding.fixed(name, true,
                new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")));
    }

    private static BiPublishedQuery query() {
        return new BiPublishedQuery(21L, "REPORTING_QUERY", 22L, 1, DIGEST_A, 31L, 32L, DIGEST_B, "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"value\",\"type\":\"integer\"}]", 1_000, 30, "order:order", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }
}
