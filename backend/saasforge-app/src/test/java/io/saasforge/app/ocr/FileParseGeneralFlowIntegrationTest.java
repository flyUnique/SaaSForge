package io.saasforge.app.ocr;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentExtractProcessor;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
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
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.assertj.core.data.Offset;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real application, published Profiles, scoped File storage and durable async/unit repositories; no cloud provider. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration,"
                        + "io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rabbitmq.autoconfigure.RabbitMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration,"
                        + "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,"
                        + "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=true", "saasforge.ai.enabled=false",
                "saasforge.messaging.outbox.enabled=true", "saasforge.messaging.consumer.enabled=false",
                "saasforge.sandbox.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
                "saasforge.file-parsing.preprocess.local-pdf-rendering-enabled=true",
                "saasforge.ocr.enabled=true", "saasforge.ocr.provider=fixture-scan", "saasforge.async-task.retry-delay=100ms",
                "saasforge.file.storage.provider=minio",
                "saasforge.file.storage.minio-region=us-east-1", "spring.main.keep-alive=false",
                "logging.file.name=/tmp/saasforge-general-file-parsing-integration-app.log"
        })
@Import(FileParseGeneralFlowIntegrationTest.FixtureConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class FileParseGeneralFlowIntegrationTest {
    private static final long APP = 984001L, TENANT = 985001L, USER = 986001L;
    private static final long PDF_APP = APP + 200, PDF_TENANT = TENANT + 200, PDF_USER = USER + 200;
    private static final String BIZ_TYPE = "GENERIC_DOCUMENT_FLOW";
    private static final String BUCKET = "general-flow-" + UUID.randomUUID();
    private static final String STORAGE_USER = "general-flow-fixture";
    private static final String STORAGE_SECRET = UUID.randomUUID().toString();
    private static final JsonMapper JSON = new JsonMapper();
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine").withDatabaseName("general_flow");
    @Container static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("saasforge.test.minio-image", "minio/minio:RELEASE.2025-09-07T16-13-09Z")))
            .withEnv("MINIO_ROOT_USER", STORAGE_USER).withEnv("MINIO_ROOT_PASSWORD", STORAGE_SECRET)
            .withCommand("server", "/data", "--console-address", ":9001").withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));
    @Autowired ConfigurableApplicationContext application;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired FileApplicationService files;
    @Autowired FileParseProfileManagementApplicationService profiles;
    @Autowired FileParseBusinessSubmissionService submissions;
    @Autowired FileParseQueryApplicationService queries;
    @Autowired FileParseExecutionUnitRepository units;
    @Autowired FileParseCandidateItemRepository candidates;
    @Autowired FileParseArtifactRepository artifacts;
    @Autowired FileParseArtifactPort artifactContents;
    @Autowired FileParseArtifactRelationRepository artifactRelations;
    @Autowired AsyncJobScheduler scheduler;
    @Autowired FailsSecondDocumentOnce extractor;
    @Autowired ScanOcrProvider scanOcr;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.file.storage.endpoint", () -> "http://127.0.0.1:" + MINIO.getMappedPort(9000));
        registry.add("saasforge.file.storage.bucket", () -> BUCKET);
        registry.add("saasforge.file.storage.access-key", () -> STORAGE_USER);
        registry.add("saasforge.file.storage.secret-key", () -> STORAGE_SECRET);
    }

    @Test void nativeMixedDocumentsExecuteEveryConfiguredStageAndRetryOnlyFailedUnit() throws Exception {
        var context = generalFlowContext(APP, TENANT, USER, "general-flow");
        String businessId = "batch-1";
        Long alphaVersion = publish(context, "native-alpha", "flow.alpha", leafStages("items", "name", "amount"), schema("items", "name", "amount"));
        Long betaVersion = publish(context, "native-beta", "flow.beta", leafStages("entries", "label", "total"), schema("entries", "label", "total"));
        List<FileParseProfileDefinition.StageDefinition> entry = List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.PREPARSE, "builtin.native-preparse", Map.of("rules", List.of(
                        Map.of("contains", "alpha", "documentType", "alpha", "confidence", 1),
                        Map.of("contains", "beta", "documentType", "beta", "confidence", 1)))),
                stage(FileParseStageCode.ROUTE, "document.route", Map.of("routes", List.of(route("alpha"), route("beta")))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of()),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
        publish(context, "native-entry", "flow.entry", entry, JSON.createObjectNode().put("type", "object"));
        List<SubmitFileParseInputItemCommand> inputs = new ArrayList<>();
        for (String type : List.of("alpha", "beta")) {
            byte[] bytes = ("{\"type\":\"" + type + "\",\"name\":\" " + type + " name \",\"value\":\"1.25\"}").getBytes(StandardCharsets.UTF_8);
            var asset = files.directUpload(new DirectFileUploadCommand(context, type + ".json", "application/json", (long) bytes.length,
                    null, "generic-flow", BIZ_TYPE, businessId, "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                    "native-" + type, new ByteArrayInputStream(bytes)));
            application.getBean(FixtureFacts.class).inputFiles.add(asset.fileCode());
            inputs.add(new SubmitFileParseInputItemCommand(asset.fileCode(), type, asset.originalFilename(), asset.contentType(),
                    asset.sizeBytes(), asset.checksumSha256(), inputs.size(), FileParseInputSourceKind.BOUND_FILE));
        }
        var submitted = submissions.submit(new SubmitBusinessFileParseCommand(context, "native-entry", inputs,
                new FileParseBusinessReference(BIZ_TYPE, businessId), "general-flow-1"));
        await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            scheduler.runDueJobs(20);
            var request = queries.get(context, submitted.requestId());
            assertThat(request.status()).withFailMessage("status=%s issues=%s stages=%s", request.status(), request.issues(), request.stageTimeline())
                    .isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        });
        var scope = new FileParseExecutionScope(TENANT, APP, submitted.requestId());
        var completed = units.findByRequest(scope);
        assertThat(completed).hasSize(2).allSatisfy(unit -> assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
        assertThat(completed).extracting(unit -> unit.plan().profileVersionId()).containsExactlyInAnyOrder(alphaVersion, betaVersion);
        assertThat(extractor.attempts.values()).extracting(AtomicInteger::get).containsExactlyInAnyOrder(1, 2);
        var stored = candidates.findByRequestId(TENANT, APP, submitted.requestId());
        assertThat(stored).hasSize(2);
        assertThat(stored).filteredOn(candidate -> candidate.profileVersionId().equals(alphaVersion)).singleElement()
                .satisfies(candidate -> assertThat(candidate.candidatePayload().at("/items/0/name").asText()).isEqualTo("alpha name"));
        assertThat(stored).filteredOn(candidate -> candidate.profileVersionId().equals(betaVersion)).singleElement()
                .satisfies(candidate -> assertThat(candidate.candidatePayload().at("/entries/0/total").decimalValue()).isEqualByComparingTo("125"));
        var request = queries.get(context, submitted.requestId());
        assertThat(request.artifacts()).extracting(artifact -> artifact.artifactRole()).contains("INPUT", "NATIVE_TEXT", "EXTRACTED_JSON");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact_relation where tenant_id=? and source_app_id=? and request_id=?",
                Long.class, TENANT, APP, submitted.requestId())).isGreaterThanOrEqualTo(4L);
        assertThat(application.getBean(FixtureFacts.class).validatedProfiles).contains(alphaVersion, betaVersion);
        var reviews = application.getBean(io.saasforge.fileparsing.application.review.FileParseReviewApplicationService.class);
        for (var candidate : stored) {
            var acceptance = new io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand(context,
                    submitted.requestId(), candidate.candidateItemId(), candidate.versionNo(), candidate.candidateDigest(), candidate.candidatePayload());
            var accepted = reviews.acceptItem(acceptance);
            assertThat(reviews.acceptItem(acceptance).reviewId()).isEqualTo(accepted.reviewId());
        }
        assertThat(application.getBean(FixtureFacts.class).adoptions.get()).isEqualTo(2);
        assertThat(queries.get(context, submitted.requestId()).status()).isEqualTo(FileParseRequestStatus.ACCEPTED);
        for (String listener : List.of("file-parsing-completion-delivery-adopted", "file-parsing.notification.adopted")) {
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where tenant_id=? and source_app_id=? and headers_payload->>'aggregateId'=? and headers_payload->>'eventType'='file-parsing.adopted' and headers_payload->>'listenerName'=?",
                    Long.class, TENANT, APP, submitted.requestId().toString(), listener)).isEqualTo(2L);
        }
    }

    @Test void publishedPdfPageStrategyUsesNativeGeometryAndOnlySendsTheScanToOcr() throws Exception {
        var context = generalFlowContext(PDF_APP, PDF_TENANT, PDF_USER, "pdf-layout");
        var outputSchema = JSON.readTree("""
                {"type":"object","required":["items"],"properties":{"items":{"type":"array",
                  "items":{"type":"object","required":["reference"],"properties":{"reference":{"type":"string"}}}}}}
                """);
        var preprocess = stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess",
                Map.of("groupingMode", "PER_INPUT", "localPdfRenderingEnabled", true));
        var inputValidation = stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of());
        var layoutRules = Map.of("version", "v2", "fields", List.of(Map.of(
                "target", "/reference", "anchor", Map.of("text", "Reference"), "direction", "RIGHT",
                "required", true, "maxDistance", 0.35,
                "scope", Map.of("rectangle", Map.of("x", 0.5, "y", 0.05, "width", 0.49, "height", 0.40)))));
        var quality = Map.of("requiredPaths", List.of("/fields/reference"));
        var nativeLayout = Map.of("code", "native-pdf", "processorCode", "document.pdf-layout-extract",
                "processorVersion", "1", "parameters", Map.of("layoutRules", layoutRules), "quality", quality,
                "onContentFailure", List.of("FIELD_MISSING"));
        var ocr = Map.of("code", "scan-ocr", "processorCode", "document.ocr-extract", "processorVersion", "1",
                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "fixture-scan"), "quality", quality);
        var clean = stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of());
        var validate = stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of());
        var build = stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of());
        var targetVersion = publish(context, "pdf-layout-target", "flow.pdf-layout", List.of(inputValidation, preprocess,
                stage(FileParseStageCode.EXTRACT, "document.strategy-extract", Map.of("strategies", List.of(nativeLayout, ocr))),
                clean, stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/fields/reference", "target", "/reference", "type", "string", "required", true))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules",
                        Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"))), validate, build),
                outputSchema, Set.of("application/pdf"));
        publish(context, "pdf-layout-entry", "flow.pdf-layout", List.of(inputValidation, preprocess,
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.ROUTE, "document.route", Map.of("routes", List.of(Map.of(
                        "routeCode", "pdf-pages", "fallback", true, "profileCode", "pdf-layout-target",
                        "profileVersionNo", 1, "granularity", "PAGE")))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()), clean,
                stage(FileParseStageCode.MAP, "builtin.map", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()), validate, build),
                JSON.createObjectNode().put("type", "object"), Set.of("application/pdf"));

        byte[] pdfBytes = mixedPdf();
        var file = files.directUpload(new DirectFileUploadCommand(context, "mixed.pdf", "application/pdf", (long) pdfBytes.length,
                null, "generic-flow", BIZ_TYPE, "pdf-pages", "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                "pdf-layout-input", new ByteArrayInputStream(pdfBytes)));
        application.getBean(FixtureFacts.class).inputFiles.add(file.fileCode());
        long requestId = submissions.submit(new SubmitBusinessFileParseCommand(context, "pdf-layout-entry", List.of(
                new SubmitFileParseInputItemCommand(file.fileCode(), "source", file.originalFilename(), file.contentType(),
                        file.sizeBytes(), file.checksumSha256(), 0, FileParseInputSourceKind.BOUND_FILE)),
                new FileParseBusinessReference(BIZ_TYPE, "pdf-pages"), "pdf-layout-request")).requestId();
        await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(100)).until(() -> {
            scheduler.runDueJobs(20);
            var status = queries.get(context, requestId).status();
            return status == FileParseRequestStatus.CANDIDATE_READY || status == FileParseRequestStatus.FAILED;
        });
        var request = queries.get(context, requestId);
        assertThat(request.status()).withFailMessage("status=%s issues=%s stages=%s", request.status(), request.issues(), request.stageTimeline())
                .isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(candidates.findByRequestId(PDF_TENANT, PDF_APP, requestId)).singleElement().satisfies(candidate -> {
            assertThat(candidate.profileVersionId()).isEqualTo(targetVersion);
            assertThat(candidate.candidatePayload().path("items")).extracting(item -> item.path("reference").asText())
                    .containsExactlyInAnyOrder("RIGHT-101", "ROTATED-202", "SCAN-303");
        });

        var stored = artifacts.findByRequestId(PDF_TENANT, PDF_APP, requestId);
        var original = stored.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.INPUT).findFirst().orElseThrow();
        assertThat(original.fileCode()).isEqualTo(file.fileCode());
        var previews = stored.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .sorted(Comparator.comparingInt(FileParseArtifact::pageIndex)).toList();
        assertThat(previews).extracting(FileParseArtifact::pageIndex).containsExactly(0, 1, 2);
        var evidence = stored.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.EVIDENCE
                && "pdf-native-layout-v1".equals(artifact.safeSummary().get("schema")))
                .sorted(Comparator.comparingInt(FileParseArtifact::pageIndex)).toList();
        assertThat(evidence).extracting(FileParseArtifact::pageIndex).containsExactly(0, 1, 2);
        var scope = new FileParseExecutionScope(PDF_TENANT, PDF_APP, requestId);
        var roots = units.findByRequest(scope);
        assertThat(roots).hasSize(3).allSatisfy(unit -> assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
        for (int index = 0; index < previews.size(); index++) {
            var preview = previews.get(index);
            var pageEvidence = evidence.get(index);
            assertThat(pageEvidence.restricted()).isTrue();
            assertThat(pageEvidence.safeSummary()).containsEntry("sourceArtifactId", preview.artifactId().toString())
                    .containsEntry("pdfArtifactId", original.artifactId().toString());
            assertThat(artifactRelations.findByChild(PDF_TENANT, PDF_APP, requestId, pageEvidence.artifactId()))
                    .extracting(FileParseArtifactRelation::parentArtifactId)
                    .containsExactlyInAnyOrder(original.artifactId(), preview.artifactId());
            JsonNode nativePage = JSON.readTree(queries.readArtifactContent(context, requestId, pageEvidence.artifactId()).bytes());
            assertThat(nativePage.path("pageIndex").asInt()).isEqualTo(index);
            assertThat(nativePage.path("pdfChecksumSha256").asText()).isEqualTo(original.checksumSha256());
            assertThat(nativePage.path("coordinateSpace").asText()).isEqualTo("DISPLAYED_CROP_BOX");
            var root = roots.stream().filter(unit -> unit.plan().artifactIds().equals(List.of(preview.artifactId())))
                    .findFirst().orElseThrow();
            var attempts = units.findAttempts(scope, root.plan().unitCode());
            if (index == 2) {
                assertThat(nativePage.path("blocks")).isEmpty();
                assertThat(attempts).hasSize(2);
                assertThat(attempts).filteredOn(attempt -> attempt.contentFailure() != null).singleElement().satisfies(attempt -> {
                    assertThat(attempt.errorCode()).isEqualTo("FILE_PARSE_PDF_LAYOUT_EMPTY_PAGE");
                    var failure = attempt.contentFailure().evidence();
                    assertThat(failure.reasons()).containsExactly(FileParseContentFailureReason.FIELD_MISSING);
                    assertThat(failure.affectedSourceArtifactIds()).containsExactly(preview.artifactId());
                    assertThat(failure.evidence()).singleElement().satisfies(reference -> {
                        assertThat(reference.artifactId()).isEqualTo(pageEvidence.artifactId());
                        assertThat(reference.checksumSha256()).isEqualTo(pageEvidence.checksumSha256());
                    });
                });
            } else {
                assertThat(attempts).singleElement().satisfies(attempt ->
                        assertThat(attempt.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
                var blocks = assertThat(nativePage.path("blocks")).extracting(block -> block.path("text").asText());
                if (index == 0) {
                    blocks.containsExactlyInAnyOrder("Reference", "LEFT-DECOY", "Reference", "RIGHT-101");
                } else {
                    blocks.containsExactlyInAnyOrder("Reference", "ROTATED-202");
                    assertThat((double) preview.width() / preview.height()).isCloseTo(0.75, Offset.offset(0.01));
                }
                verifyNativePdfField(requestId, stored, attempts.getFirst(), original, preview, pageEvidence, nativePage,
                        index == 0 ? "RIGHT-101" : "ROTATED-202", index == 0 ? 0.75 : 185.0 / 240);
            }
        }
        assertThat(scanOcr.calls).hasValue(1);
        assertThat(stored).filteredOn(artifact -> artifact.artifactRole() == FileParseArtifactRole.OCR_RAW)
                .singleElement().satisfies(raw -> assertThat(raw.safeSummary())
                        .containsEntry("sourceArtifactId", previews.getLast().artifactId().toString()));
        assertThat(artifacts.findByRequestId(PDF_TENANT, APP, requestId)).isEmpty();
        assertThat(artifacts.findByRequestId(TENANT, PDF_APP, requestId)).isEmpty();
    }

    private void verifyNativePdfField(long requestId, List<FileParseArtifact> stored, FileParseUnitSnapshot attempt,
            FileParseArtifact original, FileParseArtifact preview, FileParseArtifact layout, JsonNode nativePage,
            String value, double left) {
        assertThat(stored).filteredOn(artifact -> artifact.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON
                && attempt.createdArtifactIds().contains(artifact.artifactId())).singleElement().satisfies(extracted -> {
            assertThat(artifactRelations.findByChild(PDF_TENANT, PDF_APP, requestId, extracted.artifactId()))
                    .extracting(FileParseArtifactRelation::parentArtifactId).containsExactly(layout.artifactId());
            JsonNode payload = readArtifact(requestId, extracted);
            assertThat(payload.at("/fields/reference").asText()).isEqualTo(value);
            JsonNode field = payload.at("/fieldEvidence/0");
            assertThat(field.path("sourceArtifactId").asText()).isEqualTo(preview.artifactId().toString());
            assertThat(field.path("pdfArtifactId").asText()).isEqualTo(original.artifactId().toString());
            assertThat(field.path("layoutEvidenceArtifactId").asText()).isEqualTo(layout.artifactId().toString());
            JsonNode source = field.at("/sources/0");
            JsonNode originalBlock = nativePage.at(source.path("providerPath").asText());
            assertThat(originalBlock.path("text").asText()).isEqualTo(value);
            double actualLeft = source.at("/region/normalizedPolygon/0/x").asDouble();
            assertThat(actualLeft).isCloseTo(left, Offset.offset(0.02));
            assertThat(source.at("/region/pixelPolygon/0/x").asDouble())
                    .isCloseTo(actualLeft * preview.width(), Offset.offset(0.01));
        });
    }

    private JsonNode readArtifact(long requestId, FileParseArtifact artifact) {
        return JSON.readTree(artifactContents.readContent(new ReadFileParseArtifactContentCommand(
                PDF_TENANT, PDF_APP, requestId, artifact.fileCode(), artifact.artifactRole(), "pdf-layout-test", Set.of("application/json"))).bytes());
    }

    private static byte[] mixedPdf() throws IOException {
        try (var pdf = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var columns = new PDPage(new PDRectangle(400, 400));
            pdf.addPage(columns);
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (var content = new PDPageContentStream(pdf, columns)) {
                writePdfText(content, font, "Reference", Matrix.getTranslateInstance(20, 340));
                writePdfText(content, font, "LEFT-DECOY", Matrix.getTranslateInstance(95, 340));
                writePdfText(content, font, "Reference", Matrix.getTranslateInstance(220, 340));
                writePdfText(content, font, "RIGHT-101", Matrix.getTranslateInstance(300, 340));
            }
            var rotated = new PDPage(new PDRectangle(460, 440));
            rotated.setCropBox(new PDRectangle(60, 80, 320, 240));
            rotated.setRotation(90);
            pdf.addPage(rotated);
            try (var content = new PDPageContentStream(pdf, rotated)) {
                writePdfText(content, font, "Reference", new Matrix(0, 1, -1, 0, 110, 204));
                writePdfText(content, font, "ROTATED-202", new Matrix(0, 1, -1, 0, 110, 265));
                writePdfText(content, font, "OUTSIDE-CROP", Matrix.getTranslateInstance(8, 8));
            }
            var scan = new PDPage(new PDRectangle(400, 400));
            pdf.addPage(scan);
            try (var content = new PDPageContentStream(pdf, scan)) {
                var image = LosslessFactory.createFromImage(pdf, new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB));
                content.drawImage(image, 20, 300, 200, 50);
            }
            pdf.save(output);
            return output.toByteArray();
        }
    }

    private static void writePdfText(PDPageContentStream content, PDType1Font font, String text, Matrix matrix) throws IOException {
        content.beginText();
        content.setFont(font, 7);
        content.setTextMatrix(matrix);
        content.showText(text);
        content.endText();
    }

    @Test void ordinaryNullCandidateSurvivesTransformationMatchValidationReviewAndAdoptionInBothApps() throws Exception {
        long operator = USER + 100;
        jdbc.update("""
                insert into sys_user (id,user_type,username,display_name,status,created_at,updated_at,
                  created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?,'INTERNAL',?,'Null candidate operator','ACTIVE',now(),now(),
                  'SYSTEM',null,'test:null-candidate','SYSTEM',null,'test:null-candidate',0)
                """, operator, "null-candidate-user");
        var facts = application.getBean(NullCandidateFacts.class);
        for (int index = 0; index < 2; index++) {
            long app = APP + 100 + index, tenant = TENANT + 100 + index;
            PlatformSchemaFixture.seedScope(dataSource, app, tenant);
            jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)",
                    com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), tenant, app);
            jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now())",
                    com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), operator, tenant);
            var context = nullContext(app, tenant, operator);
            configurePublication(context);
            var outputSchema = JSON.readTree("""
                    {"type":"object","additionalProperties":false,"required":["documentNo","amount","date","tags","note"],
                     "properties":{"documentNo":{"type":"string"},"amount":{"type":"number"},"date":{"type":"string"},
                       "tags":{"type":"array","items":{"type":"string"},"uniqueItems":true},"note":{"type":"null"}}}
                    """);
            var stages = List.of(
                    stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                    stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                    stage(FileParseStageCode.EXTRACT, "builtin.native-extract", Map.of()),
                    stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of("rules", Map.of("version", "1", "trim", false,
                            "nullAliases", List.of("n/a"), "deduplicateArrays", true))),
                    stage(FileParseStageCode.NORMALIZE, "builtin.normalize", Map.of()),
                    stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                            Map.of("id", "document", "source", "/fields/documentNo", "target", "/documentNo", "type", "string", "required", true),
                            Map.of("id", "amount", "source", "/fields/amount", "target", "/amount", "type", "decimal", "factor", "100", "required", true),
                            Map.of("id", "date", "source", "/fields/date", "target", "/date", "type", "date", "pattern", "uuuu/MM/dd", "required", true),
                            Map.of("id", "tags", "source", "/fields/tags", "target", "/tags", "type", "copy", "required", true),
                            Map.of("id", "note", "source", "/fields/note", "target", "/note", "type", "copy", "required", true))))),
                    stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()),
                    stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                    stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                    stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
            Long version = publish(context, "ordinary-null-chain", "flow.null-candidate", stages, outputSchema);
            byte[] bytes = """
                    {"documentNo":"  SYNTH-NULL-001  ","amount":" 1234.56 ","date":"2026/11/04","tags":["a","a","b"],"note":"n/a"}
                    """.getBytes(StandardCharsets.UTF_8);
            String businessId = "null-candidate-" + app;
            var asset = files.directUpload(new DirectFileUploadCommand(context, "null.json", "application/json", (long) bytes.length,
                    null, "generic-flow", BIZ_TYPE, businessId, "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                    "null-input-" + app, new ByteArrayInputStream(bytes)));
            var submitted = submissions.submit(new SubmitBusinessFileParseCommand(context, "ordinary-null-chain", List.of(
                    new SubmitFileParseInputItemCommand(asset.fileCode(), "null", asset.originalFilename(), asset.contentType(),
                            asset.sizeBytes(), asset.checksumSha256(), 0, FileParseInputSourceKind.BOUND_FILE)),
                    new FileParseBusinessReference(BIZ_TYPE, businessId), "null-request-" + app));
            await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(100)).until(() -> {
                scheduler.runDueJobs(20);
                var status = queries.get(context, submitted.requestId()).status();
                return status == FileParseRequestStatus.CANDIDATE_READY || status == FileParseRequestStatus.FAILED;
            });
            var request = queries.get(context, submitted.requestId());
            assertThat(request.status()).withFailMessage("status=%s issues=%s stages=%s", request.status(), request.issues(), request.stageTimeline())
                    .isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
            assertThat(units.findByRequest(new FileParseExecutionScope(tenant, app, submitted.requestId()))).isEmpty();
            var stored = candidates.findByRequestId(tenant, app, submitted.requestId());
            assertThat(stored).hasSize(1);
            var candidate = stored.getFirst();
            var expected = JSON.readTree("""
                    {"documentNo":"SYNTH-NULL-001","amount":123456,"date":"2026-11-04","tags":["a","b"],"note":null}
                    """);
            assertThat(candidate.candidatePayload()).isEqualTo(expected);
            assertThat(candidate.profileVersionId()).isEqualTo(version);
            assertThat(candidate.candidatePayload().has("note")).isTrue();
            var reviewService = application.getBean(io.saasforge.fileparsing.application.review.FileParseReviewApplicationService.class);
            var acceptance = new io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand(context,
                    submitted.requestId(), candidate.candidateItemId(), candidate.versionNo(), candidate.candidateDigest(), expected);
            var accepted = reviewService.acceptItem(acceptance);
            assertThat(reviewService.acceptItem(acceptance).reviewId()).isEqualTo(accepted.reviewId());
            assertThat(accepted.businessResultType()).isEqualTo(BIZ_TYPE);
            assertThat(queries.get(context, submitted.requestId()).status()).isEqualTo(FileParseRequestStatus.ACCEPTED);
            assertThat(facts.adopted.get(submitted.requestId())).containsEntry("note", null);
            assertThat(candidates.findByRequestId(tenant, app + 10, submitted.requestId())).isEmpty();
            assertThat(candidates.findByRequestId(tenant + 10, app, submitted.requestId())).isEmpty();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> queries.get(nullContext(app + 10, tenant, operator), submitted.requestId()))
                    .isInstanceOf(RuntimeException.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> queries.get(nullContext(app, tenant + 10, operator), submitted.requestId()))
                    .isInstanceOf(RuntimeException.class);
            for (var other : List.of(nullContext(app + 10, tenant, operator), nullContext(app, tenant + 10, operator))) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> reviewService.acceptItem(
                        new io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand(other,
                                submitted.requestId(), candidate.candidateItemId(), candidate.versionNo(), candidate.candidateDigest(), expected)))
                        .isInstanceOf(RuntimeException.class);
            }
        }
        assertThat(facts.adopted).hasSize(2);
        assertThat(facts.adoptionCalls.get()).isEqualTo(2);
    }

    private static SecurityContext nullContext(long app, long tenant, long operator) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Null fixture", 1L),
                new AppContext(app, "app-" + app, "Null fixture", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, operator, "Null fixture operator", "INTERNAL"), Set.of(), Set.of(),
                List.of(), null, Set.of(), Set.of(), "null-candidate", AuthenticationMethod.BEARER, operator + 1);
    }

    private Long publish(SecurityContext context, String code, String handler, List<FileParseProfileDefinition.StageDefinition> stages, JsonNode schema) {
        return publish(context, code, handler, stages, schema, Set.of("application/json"));
    }

    private Long publish(SecurityContext context, String code, String handler, List<FileParseProfileDefinition.StageDefinition> stages,
            JsonNode schema, Set<String> contentTypes) {
        List<FileParseProfileDefinition.StageDefinition> weighted = new ArrayList<>();
        for (int index = 0; index < stages.size(); index++) {
            var stage = stages.get(index);
            weighted.add(new FileParseProfileDefinition.StageDefinition(stage.stageCode(), stage.processorCode(),
                    stage.stageCode() == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1",
                    index + 1 == stages.size() ? 101 - stages.size() : 1, false, stage.safeParameters()));
        }
        var created = profiles.create(context, new FileParseProfileManagementApplicationService.CreateProfileCommand(code, code, handler,
                new FileParseProfileDefinition.InputPolicy(contentTypes, 1024 * 1024, 10, 1_000_000), weighted, schema,
                new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)));
        return profiles.publishDraft(context, new FileParseProfileManagementApplicationService.PublishDraftCommand(code,
                created.draftVersion().orElseThrow().rowVersionNo())).currentVersionId();
    }
    private static List<FileParseProfileDefinition.StageDefinition> leafStages(String collection, String name, String amount) {
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                stage(FileParseStageCode.EXTRACT, "fixture.native-retry", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/fields/name", "target", "/" + name, "type", "string"),
                        Map.of("source", "/fields/value", "target", "/" + amount, "type", "decimal", "factor", "100"))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/" + collection))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
    }
    private static JsonNode schema(String collection, String name, String amount) {
        var root = JSON.createObjectNode().put("type", "object");
        root.putArray("required").add(collection);
        var item = root.putObject("properties").putObject(collection).put("type", "array").putObject("items").put("type", "object");
        item.putArray("required").add(name).add(amount);
        var itemProperties = item.putObject("properties");
        itemProperties.putObject(name).put("type", "string");
        itemProperties.putObject(amount).put("type", "number");
        return root;
    }
    private static Map<String, Object> route(String type) {
        return Map.of("routeCode", type, "when", Map.of("pointer", "/probe/documentType", "equals", type),
                "profileCode", "native-" + type, "profileVersionNo", 1, "granularity", "PAGE", "minimumConfidence", 0.8);
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, Map<String, Object> parameters) {
        return new FileParseProfileDefinition.StageDefinition(code, processor, code == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1", 1, false, parameters);
    }

    static final class NullCandidateFacts {
        final Map<Long, Map<String, Object>> adopted = new ConcurrentHashMap<>();
        final AtomicInteger adoptionCalls = new AtomicInteger();
    }

    static final class FixtureFacts {
        final Set<Long> validatedProfiles = ConcurrentHashMap.newKeySet();
        final Set<String> inputFiles = ConcurrentHashMap.newKeySet();
        final AtomicInteger adoptions = new AtomicInteger();
    }

    static final class ScanOcrProvider implements OcrProvider {
        private final AtomicInteger calls = new AtomicInteger();

        @Override public String providerCode() { return "fixture-scan"; }

        @Override public OcrProviderResult recognize(OcrProviderRequest request) {
            calls.incrementAndGet();
            return new OcrProviderResult("fixture-scan-request", "REFERENCE_PDF",
                    List.of(new OcrField("reference", "SCAN-303", 0.95)), List.of(), List.of(), List.of());
        }
    }

    static final class FailsSecondDocumentOnce implements FileParseStageProcessor {
        private final NativeDocumentExtractProcessor delegate;
        final Map<Long, AtomicInteger> attempts = new ConcurrentHashMap<>();
        FailsSecondDocumentOnce(NativeDocumentExtractProcessor delegate) { this.delegate = delegate; }
        @Override public FileParseProcessorDescriptor descriptor() {
            return FileParseProcessorDescriptor.builder("fixture.native-retry", "1", FileParseStageCode.EXTRACT)
                    .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).inputRoles(Set.of(FileParseArtifactRole.NATIVE_TEXT))
                    .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build();
        }
        @Override public long maximumInputBytes() { return delegate.maximumInputBytes(); }
        @Override public long maximumOutputBytes() { return delegate.maximumOutputBytes(); }
        @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
            Long group = context.requireWorkspace().groups().getFirst().groupId();
            int attempt = attempts.computeIfAbsent(group, ignored -> new AtomicInteger()).incrementAndGet();
            if ("flow.beta".equals(context.safeInputs().get("businessHandlerCode")) && attempt == 1) {
                throw new FileParseStageExecutionException("synthetic transient second-document failure", true);
            }
            return delegate.execute(context);
        }
    }
    private SecurityContext generalFlowContext(long app, long tenant, long user, String scenario) throws SQLException {
        PlatformSchemaFixture.seedScope(dataSource, app, tenant);
        jdbc.update("""
                insert into sys_user (id,user_type,username,display_name,status,created_at,updated_at,
                  created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?,'INTERNAL',?,'General flow operator','ACTIVE',now(),now(),
                  'SYSTEM',null,'test:general-flow','SYSTEM',null,'test:general-flow',0)
                """, user, scenario + "-user");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)", user + 2001, tenant, app);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now())", user + 2002, user, tenant);
        var context = new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Fixture", 1L),
                new AppContext(app, "app-" + app, "Fixture", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, user, "Fixture operator", "INTERNAL"), Set.of(), Set.of(),
                List.of(), null, Set.of(), Set.of(), scenario, AuthenticationMethod.BEARER, user + 1000);
        configurePublication(context);
        return context;
    }

    private void configurePublication(SecurityContext source) {
        // Internal fixture authority for the already registered operator and exact App; never HTTP input.
        var caller=new SecurityContext(source.tenantContext(),source.appContext(),source.actor(),Set.of(),
                Set.of("messaging:connection:write","messaging:connection:activate","messaging:binding:write",
                        "messaging:binding:activate","messaging:binding:default"),List.of(),source.traceId());
        io.saasforge.app.messaging.PersistentMessagingPublicationFixture.configureKafkaDefault(application,caller,"controlled");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean io.saasforge.messaging.port.BrokerClientFactory fixtureBrokerFactory() {
            return new io.saasforge.messaging.port.BrokerClientFactory() {
                @Override public io.saasforge.messaging.core.MessageBrokerType brokerType() { return io.saasforge.messaging.core.MessageBrokerType.KAFKA; }
                @Override public io.saasforge.messaging.port.BrokerProducerHandle openProducer(io.saasforge.messaging.core.ConnectionAccess access) {
                    return new io.saasforge.messaging.port.BrokerProducerHandle() {
                        @Override public void send(io.saasforge.messaging.core.MessageEnvelope envelope, io.saasforge.messaging.core.MessageChannel channel) {
                            // Controlled external boundary; this class proves durable admission, not native Broker delivery.
                        }
                        @Override public void close() { }
                    };
                }
                @Override public io.saasforge.messaging.port.BrokerConsumerHandle openConsumer(io.saasforge.messaging.core.ConnectionAccess access,
                        io.saasforge.messaging.core.ResolvedSubscription subscription, io.saasforge.messaging.port.MessageReceiver receiver) {
                    throw new UnsupportedOperationException("This fixture has no consumer role");
                }
            };
        }
        @Bean NullCandidateFacts nullCandidateFacts() { return new NullCandidateFacts(); }
        @Bean FileParseBusinessHandler nullCandidateHandler(NullCandidateFacts facts) {
            return new FileParseBusinessHandler() {
                @Override public String handlerCode() { return "flow.null-candidate"; }
                @Override public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context, FileParseBusinessReference reference, String fileCode) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    return new FileParseSubmissionAuthorization(fileCode, reference, new FileParseSourceBinding(BIZ_TYPE, reference.bizId(), "INPUT"));
                }
                @Override public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context, FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) { return FileParseBusinessReadScope.all(); }
                @Override public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseBusinessAction action) {
                    if (!BIZ_TYPE.equals(reference.bizType()) || context.principalId() != USER + 100) throw new IllegalArgumentException("null fixture business access denied");
                }
                @Override public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseCandidateView candidate) {
                    assertThat(candidate.candidate()).containsEntry("note", null);
                    return BusinessMatchResult.matched();
                }
                @Override public BusinessValidationResult validate(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseCandidateView candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    assertThat(candidate.identity().tenantId()).isEqualTo(context.tenantId());
                    assertThat(candidate.identity().sourceAppId()).isEqualTo(context.appId());
                    assertThat(candidate.candidate()).containsEntry("note", null);
                    assertThat(candidate.identity().inputReferences()).isNotEmpty();
                    assertThat(candidate.identity().artifactReferences()).isNotEmpty();
                    return BusinessValidationResult.valid();
                }
                @Override public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseReviewedCandidate candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    assertThat(candidate.candidate()).containsEntry("note", null);
                    facts.adopted.put(candidate.identity().requestId(), candidate.candidate());
                    facts.adoptionCalls.incrementAndGet();
                    return new BusinessAdoptionResult(BIZ_TYPE, reference.bizId(), "ADOPTED");
                }
            };
        }
        @Bean FixtureFacts fixtureFacts() { return new FixtureFacts(); }
        @Bean FailsSecondDocumentOnce generalFlowRetryExtractor(NativeDocumentExtractProcessor delegate) { return new FailsSecondDocumentOnce(delegate); }
        @Bean FileParseBusinessHandler generalFlowEntryHandler(FixtureFacts facts) { return handler("flow.entry", facts); }
        @Bean FileParseBusinessHandler generalFlowAlphaHandler(FixtureFacts facts) { return handler("flow.alpha", facts); }
        @Bean FileParseBusinessHandler generalFlowBetaHandler(FixtureFacts facts) { return handler("flow.beta", facts); }
        @Bean ScanOcrProvider scanOcrProvider() { return new ScanOcrProvider(); }
        @Bean FileParseBusinessHandler pdfLayoutHandler(FixtureFacts facts) { return handler("flow.pdf-layout", facts, PDF_APP, PDF_TENANT, PDF_USER); }
        private static FileParseBusinessHandler handler(String code, FixtureFacts facts) {
            return handler(code, facts, APP, TENANT, USER);
        }
        private static FileParseBusinessHandler handler(String code, FixtureFacts facts, long app, long tenant, long user) {
            return new FileParseBusinessHandler() {
                @Override public String handlerCode() { return code; }
                @Override public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context, FileParseBusinessReference reference, String fileCode) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    return new FileParseSubmissionAuthorization(fileCode, reference, new FileParseSourceBinding(BIZ_TYPE, reference.bizId(), "INPUT"));
                }
                @Override public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context, FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) { return FileParseBusinessReadScope.all(); }
                @Override public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseBusinessAction action) {
                    if (!BIZ_TYPE.equals(reference.bizType()) || context.principalId() != user) throw new IllegalArgumentException("fixture business access denied");
                }
                @Override public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseCandidateView candidate) { return BusinessMatchResult.matched(); }
                @Override public BusinessValidationResult validate(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseCandidateView candidate) {
                    requireAccess(context, reference, FileParseBusinessAction.OPERATE);
                    if (code.equals("flow.entry")) throw new IllegalStateException("routed candidate must validate with its target Handler");
                    assertThat(candidate.identity().tenantId()).isEqualTo(tenant);
                    assertThat(candidate.identity().sourceAppId()).isEqualTo(app);
                    assertThat(candidate.identity().inputReferences()).isNotEmpty().allSatisfy(referenceValue ->
                            assertThat(facts.inputFiles).contains(referenceValue.fileCode()));
                    assertThat(candidate.identity().artifactReferences()).isNotEmpty();
                    facts.validatedProfiles.add(candidate.identity().profileVersionId());
                    return BusinessValidationResult.valid();
                }
                @Override public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference, FileParseReviewedCandidate candidate) {
                    facts.adoptions.incrementAndGet();
                    return new BusinessAdoptionResult(BIZ_TYPE, reference.bizId(), "ADOPTED");
                }
            };
        }
    }
}
