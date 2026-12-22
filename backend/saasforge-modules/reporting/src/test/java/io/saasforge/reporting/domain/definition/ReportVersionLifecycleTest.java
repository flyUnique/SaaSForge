package io.saasforge.reporting.domain.definition;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportVersionLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Test
    void publicationRequiresCurrentSuccessfulValidationAndFreezesThePlan() {
        ReportVersion draft = draftVersion();

        assertThatThrownBy(() -> draft.publish(7L, NOW))
                .hasMessage("Report publication requires successful current validation");

        ReportVersion validated = draft.withValidation(validCompilation(), 7L, NOW);
        ReportVersion published = validated.publish(7L, NOW.plusSeconds(1));

        assertThat(published.status()).isEqualTo(ReportVersionStatus.PUBLISHED);
        assertThat(published.compiledPlan()).isNotNull();
        assertThat(published.compiledPlanDigest()).isEqualTo(validCompilation().compiledPlanDigest());
    }

    @Test
    void validationAndPublicationRejectACompilationForDifferentDefinitionContent() {
        ReportVersion draft = ReportVersion.draft(100L, 20L, 10L, 1, payload(), "current-definition", 7L, NOW);
        ReportCompilationResult staleCompilation = compilation("stale-definition");

        assertThatThrownBy(() -> draft.withValidation(staleCompilation, 7L, NOW))
                .hasMessage("Report validation does not match current definition content");

        ReportVersion staleValidatedDraft = new ReportVersion(
                100L, 20L, 10L, 1, ReportVersionStatus.DRAFT, payload(), "current-definition",
                ReportValidationResult.from(staleCompilation, NOW), ReportVersionAudit.created(7L, NOW)
        );
        assertThatThrownBy(() -> staleValidatedDraft.publish(7L, NOW.plusSeconds(1)))
                .hasMessage("Report publication requires successful current validation");
    }

    @Test
    void definitionAllowsOnlyOneCurrentDraftAndNeedsAPublishedVersionToExecute() {
        ReportDefinition definition = ReportDefinition.create(10L, 20L, "sales", "Sales", null, 100L, 7L, NOW);

        assertThat(definition.currentDraftVersionId()).isEqualTo(100L);
        assertThat(definition.currentPublishedVersionId()).isNull();
        assertThat(definition.canExecute()).isFalse();
        assertThatThrownBy(() -> definition.createDraft(101L, 7L, NOW.plusSeconds(1)))
                .hasMessage("Report definition already has a current draft");

        ReportDefinition published = definition.publish(100L, 7L, NOW.plusSeconds(1));
        assertThat(published.currentDraftVersionId()).isNull();
        assertThat(published.currentPublishedVersionId()).isEqualTo(100L);
        assertThat(published.canExecute()).isTrue();
    }

    @Test
    void publishedVersionClonesToNewDraftRevisionAndArchivesWithoutChangingContent() {
        ReportVersion published = draftVersion().withValidation(validCompilation(), 7L, NOW)
                .publish(7L, NOW.plusSeconds(1));
        ReportVersion draft = published.cloneToDraft(102L, 2, 8L, NOW.plusSeconds(2));
        ReportVersion archived = published.archive(9L, NOW.plusSeconds(3));

        assertThat(draft.status()).isEqualTo(ReportVersionStatus.DRAFT);
        assertThat(draft.revisionNo()).isEqualTo(2);
        assertThat(draft.payload()).isEqualTo(published.payload());
        assertThat(archived.status()).isEqualTo(ReportVersionStatus.ARCHIVED);
        assertThat(archived.payload()).isEqualTo(published.payload());
        assertThat(archived.compiledPlan()).isEqualTo(published.compiledPlan());
        assertThat(archived.dependencies()).isEqualTo(published.dependencies());
        assertThat(archived.definitionContentDigest()).isEqualTo(published.definitionContentDigest());
        assertThat(archived.compiledPlanDigest()).isEqualTo(published.compiledPlanDigest());
        assertThatThrownBy(() -> published.cloneToDraft(103L, 1, 8L, NOW.plusSeconds(2)))
                .hasMessage("newRevisionNo must be greater than the published revision");
    }

    @Test
    void lifecycleTimestampsMustNotMoveBackwardAndArchivedDefinitionsRejectDraftsAndPublication() {
        ReportDefinition definition = ReportDefinition.create(10L, 20L, "sales", "Sales", null, 100L, 7L, NOW);

        assertThatThrownBy(() -> definition.archive(7L, NOW.minusSeconds(1)))
                .hasMessage("timestamps must be monotonic");

        ReportDefinition archived = definition.archive(7L, NOW.plusSeconds(1));
        assertThat(archived.enabled()).isFalse();
        assertThat(archived.archivedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThatThrownBy(() -> archived.createDraft(101L, 7L, NOW.plusSeconds(2)))
                .hasMessage("Archived report definition cannot create drafts");
        assertThatThrownBy(() -> archived.publish(100L, 7L, NOW.plusSeconds(2)))
                .hasMessage("Archived report definition cannot publish");
    }

    private static ReportVersion draftVersion() {
        return ReportVersion.draft(100L, 20L, 10L, 1, payload(), "definition-digest", 7L, NOW);
    }

    private static ReportCompilationResult validCompilation() {
        return compilation("definition-digest");
    }

    private static ReportCompilationResult compilation(String definitionContentDigest) {
        CompiledReportPlan plan = new CompiledReportPlan(
                "report-compiler-v1", 1, new tools.jackson.databind.json.JsonMapper().createObjectNode(), Map.of(), List.of(new ReportPlanLayer(List.of())),
                List.of(), definitionContentDigest, "plan-digest"
        );
        return new ReportCompilationResult(plan, definitionContentDigest, "plan-digest", List.of(), List.of());
    }

    private static ReportDefinitionPayload payload() {
        return new ReportDefinitionPayload(
                1, "Sales", List.of(), List.of(), new ReportWorkbook(List.of()), List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT
        );
    }
}
