package io.saasforge.app.ocr;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.security.SecurityContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Test-only business owner; all parsing, file IO, repositories and transactions are the application beans. */
final class OcrFileParsingFlowFixture {
    static final String BIZ_TYPE = "OCR_RUNTIME_FLOW";
    static final String BIZ_ROLE = "INPUT";
    private static final String HANDLER = "ocr-runtime-flow.business";

    private OcrFileParsingFlowFixture() {
    }

    static void verify(ConfigurableApplicationContext application, SecurityContext context,
                       String providerCode, String fileCode, String bizId) {
        verify(application, context, providerCode, fileCode, bizId, false);
    }

    static Long submit(ConfigurableApplicationContext application, SecurityContext context,
                       String providerCode, String fileCode, String bizId, boolean detectRegions) {
        ObjectMapper mapper = application.getBean(ObjectMapper.class);
        var profiles = application.getBean(FileParseProfileManagementApplicationService.class);
        String profileCode = "ocr-runtime-flow-" + bizId;
        var created = profiles.create(context, new FileParseProfileManagementApplicationService.CreateProfileCommand(
                profileCode, "OCR runtime flow " + providerCode, HANDLER,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 20L * 1024 * 1024, 20, 40_000_000L),
                List.of(
                        stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                        stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", detectRegions
                                ? Map.of("groupingMode", "PER_INPUT", "regions", Map.of("detectorCode", "ocr.layout-groups",
                                        "emptyResultPolicy", "KEEP_PAGE", "options", Map.of("kind", "absent-group", "executionProfile", Map.of("code", "fixture-" + providerCode, "version", "1"))))
                                : Map.of("groupingMode", "PER_INPUT")),
                        stage(FileParseStageCode.EXTRACT, "document.ocr-extract", Map.of(
                                "ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", providerCode)),
                        stage(FileParseStageCode.NORMALIZE, "builtin.normalize", Map.of()),
                        stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                        stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                        stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of())
                ), mapper.createObjectNode().put("type", "object").put("additionalProperties", true),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)));
        var published = profiles.publishDraft(context,
                new FileParseProfileManagementApplicationService.PublishDraftCommand(
                        profileCode, created.draftVersion().orElseThrow().rowVersionNo()));
        assertThat(published.currentVersion().orElseThrow().stageConfig())
                .filteredOn(stage -> stage.stageCode() == FileParseStageCode.EXTRACT)
                .singleElement().satisfies(stage -> assertThat(stage.safeParameters())
                        .containsEntry("ocrProviderCode", providerCode));

        var asset = application.getBean(FileApplicationService.class).getByCode(context, fileCode);
        var command = new SubmitBusinessFileParseCommand(context, profileCode,
                List.of(new SubmitFileParseInputItemCommand(fileCode, "source", asset.originalFilename(),
                        asset.contentType(), asset.sizeBytes(), asset.checksumSha256(), 0,
                        FileParseInputSourceKind.BOUND_FILE)),
                new FileParseBusinessReference(BIZ_TYPE, bizId), "fileparse:" + bizId + ":" + providerCode);
        var submissions = application.getBean(FileParseBusinessSubmissionService.class);
        var submitted = submissions.submit(command);
        assertThat(submitted.profileVersionId()).isEqualTo(published.currentVersionId());
        assertThat(submissions.submit(command).requestId()).isEqualTo(submitted.requestId());
        return submitted.requestId();
    }

    static Long verify(ConfigurableApplicationContext application, SecurityContext context,
                       String providerCode, String fileCode, String bizId, boolean detectRegions) {
        Long requestId = submit(application, context, providerCode, fileCode, bizId, detectRegions);
        JdbcTemplate jdbc = application.getBean(JdbcTemplate.class);
        // Test-only immutable adoption facts, intentionally without physical relationships.
        jdbc.execute("""
                create table if not exists ocr_runtime_flow_adoption (
                    tenant_id bigint not null,
                    source_app_id bigint not null,
                    candidate_item_id bigint not null,
                    request_id bigint not null,
                    biz_id text not null,
                    actor_id bigint not null,
                    adopted_at timestamp with time zone not null,
                    candidate_payload jsonb not null,
                    primary key (tenant_id, source_app_id, candidate_item_id)
                )
                """);
        ObjectMapper mapper = application.getBean(ObjectMapper.class);
        var queries = application.getBean(FileParseQueryApplicationService.class);
        await().atMost(Duration.ofSeconds(25)).pollInterval(Duration.ofMillis(100))
                .failFast("file parse reached an unrecoverable status",
                        () -> {
                            var current = queries.get(context, requestId);
                            if (current.status() == FileParseRequestStatus.FAILED) {
                                throw new AssertionError("file parse failed: issues=" + current.issues()
                                        + "; stages=" + current.stageTimeline());
                            }
                            return false;
                        })
                .untilAsserted(() -> {
            var current = queries.get(context, requestId);
            assertThat(current.status()).withFailMessage("file parse status=%s issues=%s stages=%s",
                    current.status(), current.issues(), current.stageTimeline())
                    .isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        });
        var request = queries.get(context, requestId);
        assertThat(request.artifacts()).extracting(artifact -> artifact.artifactRole())
                .contains("INPUT", "PREPROCESS_PAGE", "OCR_RAW", "EXTRACTED_JSON");
        var items = queries.listCandidateItems(context, requestId);
        assertThat(items).hasSize(1);
        var candidate = queries.getCandidateItem(context, requestId, items.getFirst().candidateItemId());
        assertThat(candidate.state()).isEqualTo(FileParseCandidateItemState.READY);
        assertThat(candidate.candidate().path("layout").path("providerCode").asText()).isEqualTo(providerCode);
        assertThat(candidate.candidate().path("ocrSource").path("sourceArtifactId").asText()).isNotBlank();
        assertThat(candidate.candidate().path("ocrSource").path("ocrArtifactId").asText()).isNotBlank();
        assertThat(candidate.candidate().path("textBlocks").isEmpty()).isFalse();
        var raw = request.artifacts().stream().filter(artifact -> artifact.artifactRole().equals("OCR_RAW")
                        && !artifact.safeSummary().containsKey("detectorCode"))
                .findFirst().orElseThrow();
        var extracted = request.artifacts().stream().filter(artifact -> artifact.artifactRole().equals("EXTRACTED_JSON"))
                .findFirst().orElseThrow();
        var sourcePage = request.artifacts().stream().filter(artifact -> artifact.artifactRole().equals("PREPROCESS_PAGE"))
                .findFirst().orElseThrow();
        var artifacts = application.getBean(FileParseArtifactPort.class);
        var rawPayload = mapper.readTree(artifacts.readContent(new ReadFileParseArtifactContentCommand(
                context.tenantId(), context.appId(), requestId, raw.fileCode(), FileParseArtifactRole.OCR_RAW,
                "ocr-runtime-flow-verify", Set.of("application/json"))).bytes());
        var extractedPayload = mapper.readTree(artifacts.readContent(new ReadFileParseArtifactContentCommand(
                context.tenantId(), context.appId(), requestId, extracted.fileCode(), FileParseArtifactRole.EXTRACTED_JSON,
                "ocr-runtime-flow-verify", Set.of("application/json"))).bytes());
        var candidateLayout = mapper.convertValue(candidate.candidate().path("layout"), OcrLayout.class);
        assertThat(mapper.convertValue(rawPayload.path("layout"), OcrLayout.class)).isEqualTo(candidateLayout);
        assertThat(mapper.convertValue(extractedPayload.path("layout"), OcrLayout.class)).isEqualTo(candidateLayout);
        assertThat(candidate.candidate().path("ocrSource").path("sourceArtifactId").asText())
                .isEqualTo(sourcePage.artifactId().toString());
        assertThat(candidate.candidate().path("ocrSource").path("ocrArtifactId").asText())
                .isEqualTo(raw.artifactId().toString());
        var layoutPage = rawPayload.path("layout").path("pages").get(0);
        assertThat(layoutPage.path("width").asInt()).isEqualTo(100);
        assertThat(layoutPage.path("blocks").get(0).path("region").path("normalizedPolygon").get(0).path("x").asDouble())
                .isEqualTo(0.1);
        var reviews = application.getBean(FileParseReviewApplicationService.class);
        var acceptance = new AcceptFileParseCandidateItemCommand(context, requestId,
                candidate.candidateItemId(), candidate.versionNo(), candidate.candidateDigest(), candidate.candidate());
        var accepted = reviews.acceptItem(acceptance);
        assertThat(accepted.decision()).isEqualTo(FileParseReviewDecision.ACCEPTED);
        assertThat(accepted.reviewerId()).isEqualTo(context.actor().actorId());
        assertThat(reviews.acceptItem(acceptance).reviewId()).isEqualTo(accepted.reviewId());
        assertThat(queries.get(context, requestId).status()).isEqualTo(FileParseRequestStatus.ACCEPTED);
        assertThat(queries.getCandidateItem(context, requestId, candidate.candidateItemId()).state())
                .isEqualTo(FileParseCandidateItemState.ACCEPTED);
        assertThat(jdbc.queryForObject("""
                select count(*) from ocr_runtime_flow_adoption
                where tenant_id = ? and source_app_id = ? and candidate_item_id = ? and actor_id = ?
                """, Long.class, context.tenantId(), context.appId(), candidate.candidateItemId(),
                context.actor().actorId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("""
                select candidate_payload::text from ocr_runtime_flow_adoption
                where tenant_id = ? and source_app_id = ? and candidate_item_id = ?
                """, String.class, context.tenantId(), context.appId(), candidate.candidateItemId()))
                .contains(providerCode);
        return requestId;
    }

    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code,
                                                                    String processor, Map<String, Object> parameters) {
        int weight = code == FileParseStageCode.PREPROCESS || code == FileParseStageCode.EXTRACT ? 25 : 10;
        return new FileParseProfileDefinition.StageDefinition(code, processor, code == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1", weight, false, parameters);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        FileParseBusinessHandler ocrRuntimeFlowBusinessHandler(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
            return new FileParseBusinessHandler() {
                @Override
                public String handlerCode() {
                    return HANDLER;
                }

                @Override
                public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context,
                        FileParseBusinessReference reference, String fileCode) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    return new FileParseSubmissionAuthorization(fileCode, reference,
                            new FileParseSourceBinding(BIZ_TYPE, reference.bizId(), BIZ_ROLE));
                }

                @Override
                public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context,
                        FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) {
                    Objects.requireNonNull(context, "context");
                    return FileParseBusinessReadScope.all();
                }

                @Override
                public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference,
                                          FileParseBusinessAction action) {
                    Objects.requireNonNull(context, "context");
                    if (!BIZ_TYPE.equals(reference.bizType())) {
                        throw new IllegalArgumentException("unsupported runtime flow business type");
                    }
                }

                @Override
                public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference,
                                                  FileParseCandidateView candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    return BusinessMatchResult.matched();
                }

                @Override
                public BusinessValidationResult validate(FileParseBusinessContext context,
                        FileParseBusinessReference reference, FileParseCandidateView candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    return BusinessValidationResult.valid();
                }

                @Override
                public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference,
                                                     FileParseReviewedCandidate candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(candidate.identity().tenantId()).isEqualTo(context.tenantId());
                    assertThat(candidate.identity().sourceAppId()).isEqualTo(context.appId());
                    jdbc.update("""
                            insert into ocr_runtime_flow_adoption
                            (tenant_id, source_app_id, candidate_item_id, request_id, biz_id, actor_id, adopted_at, candidate_payload)
                            values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                            """, context.tenantId(), context.appId(), candidate.identity().candidateItemId(),
                            candidate.identity().requestId(), reference.bizId(), context.principalId(), Timestamp.from(clock.instant()),
                            mapper.writeValueAsString(candidate.candidate()));
                    return new BusinessAdoptionResult("OCR_RUNTIME_FLOW_RESULT", reference.bizId(),
                            "adopted:" + candidate.identity().candidateItemId());
                }
            };
        }
    }
}
