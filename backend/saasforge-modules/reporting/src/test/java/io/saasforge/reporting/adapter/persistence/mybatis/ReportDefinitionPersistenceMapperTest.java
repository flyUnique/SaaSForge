package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.definition.ReportValidationResult;
import io.saasforge.reporting.domain.definition.ReportVersionAudit;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportDefinitionPersistenceMapperTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportDefinitionPersistenceMapper mapper = new ReportDefinitionPersistenceMapper(canonicalJson);

    @Test
    void definitionJsonRoundTripsThroughTheCanonicalContract() {
        ReportVersion source = draft();

        ReportVersionEntity entity = mapper.toEntity(source);

        assertThat(mapper.toDomain(entity)).isEqualTo(source);
        assertThat(entity.getDefinitionJson()).isEqualTo(canonicalJson.write(source.payload()));
    }

    @Test
    void dependenciesArePersistedInDeterministicIdentityOrder() {
        ReportVersion source = draft();
        List<ReportDependency> dependencies = List.of(
                new ReportDependency(ReportDependencyType.REPORT_RENDERER, "workbook", null, "1", "b".repeat(64)),
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "sales", 11L, "2", "a".repeat(64))
        );

        assertThat(mapper.toDependencyEntities(source, dependencies, Instant.parse("2026-08-22T00:00:00Z")))
                .extracting(entity -> entity.getDependencyType() + ":" + entity.getDependencyKey())
                .containsExactly("BI_DATASET_VERSION:null", "REPORT_RENDERER:workbook");
    }

    @Test
    void datasetAliasesShareOneImmutableNativeVersionIdentity() {
        var dependencies = List.of(
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "sales", 11L, "2", "a".repeat(64)),
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "other_sales", 11L, "2", "a".repeat(64)),
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "historical_sales", 12L, "1", "b".repeat(64)));

        assertThat(mapper.toDependencyEntities(draft(), dependencies, Instant.parse("2026-08-22T00:00:00Z")))
                .extracting(entity -> entity.getDependencyResourceId())
                .containsExactly(11L, 12L);
    }

    @Test
    void unsupportedSchemaVersionHasTheStableReportingCode() {
        ReportVersionEntity entity = mapper.toEntity(draft());
        entity.setSchemaVersion(2);

        assertThatThrownBy(() -> mapper.toDomain(entity))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED);
    }

    @Test
    void definitionJsonSchemaVersionIsReportedAsUnsupported() {
        ReportVersionEntity entity = mapper.toEntity(draft());
        entity.setDefinitionJson(entity.getDefinitionJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2"));

        assertThatThrownBy(() -> mapper.toDomain(entity))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED);
    }

    @Test
    void compiledPlanJsonSchemaVersionIsReportedAsUnsupported() {
        ReportVersionEntity entity = mapper.toEntity(validatedDraft());
        int schemaVersionOffset = entity.getCompiledPlanJson().lastIndexOf("\"schemaVersion\":1");
        entity.setCompiledPlanJson(entity.getCompiledPlanJson().substring(0, schemaVersionOffset)
                + "\"schemaVersion\":2" + entity.getCompiledPlanJson().substring(schemaVersionOffset + 17));

        assertThatThrownBy(() -> mapper.toDomain(entity))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED);
    }

    @Test
    void compiledPlanRoundTripsThroughTheCanonicalContract() {
        ReportVersion source = validatedDraft();

        assertThat(mapper.toDomain(mapper.toEntity(source)).compiledPlan()).isEqualTo(source.compiledPlan());
    }

    @Test
    void validationJsonOver64KiBIsRejectedBeforeWriteAndAfterRead() {
        ReportVersion source = validationWithIssue("x".repeat(64 * 1024));

        assertThatThrownBy(() -> mapper.toEntity(source)).isInstanceOf(IllegalArgumentException.class);

        ReportVersionEntity entity = mapper.toEntity(validatedDraft());
        entity.setValidationJson("{" + "\"x\":\"" + "x".repeat(64 * 1024) + "\"}");
        assertThatThrownBy(() -> mapper.toDomain(entity)).isInstanceOf(ReportingRuntimeException.class);
    }

    @Test
    void nullablePublishedAndArchivedTimestampsRoundTripWhileRequiredAuditTimestampsAreRejected() {
        ReportVersionEntity entity = mapper.toEntity(draft());
        assertThat(mapper.toDomain(entity).audit().publishedAt()).isNull();
        assertThat(mapper.toDomain(entity).audit().archivedAt()).isNull();

        entity.setCreatedAt(null);
        assertThatThrownBy(() -> mapper.toDomain(entity)).isInstanceOf(ReportingRuntimeException.class);
    }

    @Test
    void mapsEveryVersionStatusAndDependencyTypeWithoutDefaults() {
        ReportVersion draft = draft();
        ReportVersion published = validatedDraft().publish(9L, Instant.parse("2026-08-22T00:00:01Z"));
        ReportVersion archived = published.archive(9L, Instant.parse("2026-08-22T00:00:02Z"));

        assertThat(List.of(draft, published, archived).stream().map(mapper::toEntity).map(mapper::toDomain)
                .map(ReportVersion::status)).containsExactly(ReportVersionStatus.DRAFT, ReportVersionStatus.PUBLISHED,
                ReportVersionStatus.ARCHIVED);

        List<ReportDependency> dependencies = List.of(
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "dataset", 11L, "2", "a".repeat(64)),
                new ReportDependency(ReportDependencyType.BI_METRIC_VERSION, "metric", 12L, "3", "b".repeat(64)),
                new ReportDependency(ReportDependencyType.REPORT_FUNCTION, "sum", null, "1", "c".repeat(64)),
                new ReportDependency(ReportDependencyType.REPORT_RENDERER, "workbook", null, "1", "d".repeat(64)));
        assertThat(mapper.toDependencyEntities(draft, dependencies, Instant.parse("2026-08-22T00:00:00Z")).stream()
                .map(mapper::toDomain).map(ReportDependency::dependencyType))
                .containsExactly(ReportDependencyType.BI_DATASET_VERSION, ReportDependencyType.BI_METRIC_VERSION,
                        ReportDependencyType.REPORT_FUNCTION, ReportDependencyType.REPORT_RENDERER);
    }

    private static ReportVersion draft() {
        Instant now = Instant.parse("2026-08-22T00:00:00Z");
        return ReportVersion.draft(200L, 3L, 100L, 1,
                new ReportDefinitionPayload(1, "Sales", List.of(), List.of(), new ReportWorkbook(List.of()), List.of(),
                        new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT),
                "a".repeat(64), 9L, now);
    }

    private static ReportVersion validatedDraft() {
        return validationWithIssue(null);
    }

    private static ReportVersion validationWithIssue(String issueMessage) {
        ReportVersion draft = draft();
        CompiledReportPlan plan = new CompiledReportPlan("report-compiler-v1", 1, new ReportCanonicalJson().tree(draft.payload()),
                Map.of(), List.of(new ReportPlanLayer(List.of())), List.of(), draft.currentDefinitionContentDigest(), "b".repeat(64));
        List<io.saasforge.reporting.domain.plan.ReportValidationIssue> issues = issueMessage == null ? List.of()
                : List.of(new io.saasforge.reporting.domain.plan.ReportValidationIssue("INVALID", issueMessage, null, List.of()));
        return new ReportVersion(draft.id(), draft.appId(), draft.reportDefinitionId(), draft.revisionNo(), ReportVersionStatus.DRAFT,
                draft.payload(), draft.currentDefinitionContentDigest(),
                new ReportValidationResult(draft.currentDefinitionContentDigest(), plan, "b".repeat(64), List.of(), issues, draft.audit().updatedAt()),
                new ReportVersionAudit(draft.audit().createdBy(), draft.audit().createdAt(), draft.audit().updatedBy(),
                        draft.audit().updatedAt(), null, null, null, null));
    }
}
