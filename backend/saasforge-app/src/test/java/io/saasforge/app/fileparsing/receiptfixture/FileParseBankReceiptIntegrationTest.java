package io.saasforge.app.fileparsing.receiptfixture;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.messaging.PersistentMessagingPublicationFixture;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseCheckpointCommand;
import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseRouteCommand;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.query.FileParseRequestView;
import io.saasforge.fileparsing.application.query.FileParseStageTimelineView;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRoutingProvider.ReleaseRef;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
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
import java.io.ByteArrayInputStream;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Runs the assembled application with native source files, isolated PostgreSQL and MinIO. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration,"
                        + "io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rabbitmq.autoconfigure.RabbitMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration,"
                        + "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,"
                        + "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=true",
                "saasforge.messaging.outbox.enabled=true",
                "saasforge.messaging.consumer.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.sandbox.enabled=false",
                "saasforge.scheduled-task.bootstrap-enabled=false",
                "saasforge.async-task.retry-delay=100ms",
                "saasforge.file-parsing.request-trigger-mode=SCHEDULED",
                "saasforge.file.storage.provider=minio",
                "saasforge.file.storage.minio-region=us-east-1",
                "spring.main.keep-alive=false"
        })
@Import(BankReceiptTestBusiness.Configuration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class FileParseBankReceiptIntegrationTest {
    private static final long APP = 987001L;
    private static final long TENANT = 987101L;
    private static final String BUCKET = "receipt-fixture-" + UUID.randomUUID();
    private static final String STORAGE_USER = "receipt-fixture";
    private static final String STORAGE_SECRET = UUID.randomUUID().toString();
    private static final String ENTRY_PROFILE = "bank-receipt-entry";
    private static final JsonMapper JSON = new JsonMapper();

    @Container static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine").withDatabaseName("bank_receipt");
    @Container static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("saasforge.test.minio-image", "minio/minio:RELEASE.2025-09-07T16-13-09Z")))
            .withEnv("MINIO_ROOT_USER", STORAGE_USER)
            .withEnv("MINIO_ROOT_PASSWORD", STORAGE_SECRET)
            .withCommand("server", "/data", "--console-address", ":9001")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    @Autowired ConfigurableApplicationContext application;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired BankReceiptTestBusiness business;
    @Autowired FileApplicationService files;
    @Autowired FileParseProfileManagementApplicationService profiles;
    @Autowired FileParseProfileRepository profileRepository;
    @Autowired FileParseRoutingConfiguration routing;
    @Autowired FileParseBusinessSubmissionService submissions;
    @Autowired FileParseCheckpointApplicationService checkpoints;
    @Autowired FileParseQueryApplicationService queries;
    @Autowired FileParseReviewApplicationService reviews;
    @Autowired FileParseExecutionUnitRepository units;
    @Autowired FileParseStageReceiptRepository receipts;
    @Autowired FileParseCandidateItemRepository candidates;
    @Autowired AsyncJobScheduler scheduler;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.file.storage.endpoint", () -> "http://127.0.0.1:" + MINIO.getMappedPort(9000));
        registry.add("saasforge.file.storage.bucket", () -> BUCKET);
        registry.add("saasforge.file.storage.access-key", () -> STORAGE_USER);
        registry.add("saasforge.file.storage.secret-key", () -> STORAGE_SECRET);
    }

    @Test
    void bindsReleaseRoutesAcrossBanksAndResumesManualSelectionBeforeReview() throws SQLException {
        business.initializeSchema();
        var operator = operator(APP, TENANT, 987201L);
        var otherApp = operator(APP + 1, TENANT, 987202L);
        var otherTenant = operator(APP, TENANT + 1, 987203L);
        var entryOperator = operator(APP, TENANT, 987204L);
        var installed = installProfiles(operator);
        var otherInstalled = installProfiles(otherApp);

        var firstVersion = business.publish(operator, installed.entry(), routing, "v1", "release-one");
        var competingRelease = business.publish(otherApp, otherInstalled.entry(), routing, "v1", "other-app");
        assertThat(competingRelease.digest()).isNotEqualTo(firstVersion.digest());

        var unknownInput = upload(operator, "manual", List.of(
                Map.of("issuer", "Unreadable", "edition", "classic", "narrative", "MEMO:confirmed", "amount", "99.01"),
                Map.of("issuer", "Harbor Mark", "edition", "classic", "description", "already matched#OCR#", "value", "2.70")));
        var unresolved = submissions.submit(unknownInput);
        awaitStatus(operator, unresolved.requestId(), FileParseRequestStatus.WAITING_CONFIRMATION);
        var open = checkpoints.getOpen(operator, unresolved.requestId()).orElseThrow();
        assertThat(open.checkpointType()).isEqualTo(FileParseCheckpointType.ROUTE_CONFIRMATION);
        assertThat(open.stageCode()).isEqualTo(FileParseStageCode.ROUTE);
        assertThat(open.safeSummary()).containsEntry("releaseDigest", firstVersion.digest());
        var choices = JSON.valueToTree(open.safeSummary()).path("choices");
        assertThat(choices.size()).isEqualTo(1);
        Long unresolvedGroup = Long.valueOf(choices.propertyNames().iterator().next());
        assertThat(choices.path(unresolvedGroup.toString()).valueStream().map(JsonNode::asText))
                .containsExactlyInAnyOrder("river-classic", "river-digital", "harbor-classic");
        assertThat(unitsFor(operator, unresolved.requestId())).isEmpty();
        assertThat(queries.get(operator, unresolved.requestId()).stageTimeline())
                .noneMatch(row -> "EXTRACT".equals(row.stageCode()));

        var initialInput = upload(operator, "automatic", List.of(
                Map.of("issuer", "River Mark", "edition", "classic", "narrative", "MEMO:paper", "amount", "12.30"),
                Map.of("issuer", "River Bank", "edition", "digital", "remark", "PRINTED", "finalAmount", "22.20"),
                Map.of("issuer", "Harbor Mark", "edition", "classic", "description", "store#OCR#", "value", "4.15")));
        var initial = submissions.submit(initialInput);
        assertThat(unitsFor(operator, initial.requestId())).isEmpty();
        var newerVersion = business.publish(operator, installed.entry(), routing, "v2", "release-two");
        assertThat(newerVersion.digest()).isNotEqualTo(firstVersion.digest());
        var duplicate = submissions.submit(unknownInput);
        assertThat(duplicate.requestId()).isEqualTo(unresolved.requestId());
        assertThat(duplicate.reusedExisting()).isTrue();
        assertThatThrownBy(() -> checkpoints.confirmRoute(new ConfirmFileParseRouteCommand(
                otherApp, unresolved.requestId(), open.checkpointId(), open.versionNo(),
                Map.of(unresolvedGroup, "river-classic"), "Wrong App")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> checkpoints.confirmRoute(new ConfirmFileParseRouteCommand(
                otherTenant, unresolved.requestId(), open.checkpointId(), open.versionNo(),
                Map.of(unresolvedGroup, "river-classic"), "Wrong tenant")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> checkpoints.confirmRoute(new ConfirmFileParseRouteCommand(
                operator, unresolved.requestId(), open.checkpointId(), open.versionNo(),
                Map.of(unresolvedGroup, "foreign-layout"), "Invalid route")))
                .isInstanceOf(IllegalArgumentException.class);
        business.grantEntryAccess(operator, "manual", entryOperator.actor().actorId());
        assertThat(checkpoints.getOpen(entryOperator, unresolved.requestId()).orElseThrow().checkpointId())
                .isEqualTo(open.checkpointId());
        assertThatThrownBy(() -> checkpoints.confirmRoute(new ConfirmFileParseRouteCommand(
                entryOperator, unresolved.requestId(), open.checkpointId(), open.versionNo(),
                Map.of(unresolvedGroup, "river-classic"), "Entry operator has no target access")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Receipt business case is not accessible");
        assertThat(unitsFor(operator, unresolved.requestId())).isEmpty();
        assertThat(queries.get(operator, unresolved.requestId()).status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);

        assertThatThrownBy(() -> checkpoints.confirm(new ConfirmFileParseCheckpointCommand(operator,
                unresolved.requestId(), open.checkpointId(), open.versionNo(), List.of(), List.of(), List.of(), null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(checkpoints.getOpen(operator, unresolved.requestId()).orElseThrow().versionNo())
                .isEqualTo(open.versionNo());

        var confirmed = checkpoints.confirmRoute(new ConfirmFileParseRouteCommand(operator,
                unresolved.requestId(), open.checkpointId(), open.versionNo(),
                Map.of(unresolvedGroup, "river-classic"), "Operator recognized the printed layout"));
        assertThat(confirmed.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(confirmed.resolvedById()).isEqualTo(operator.actor().actorId());

        Long newRequest = submissions.submit(upload(operator, "after-release", List.of(
                Map.of("issuer", "River Mark", "edition", "classic", "narrative", "MEMO:fresh", "amount", "8.55")))).requestId();
        Long otherRequest = submissions.submit(upload(otherApp, "other-app", List.of(
                Map.of("issuer", "River Mark", "edition", "classic", "narrative", "MEMO:isolated", "amount", "7.50")))).requestId();

        awaitStatus(operator, initial.requestId(), FileParseRequestStatus.CANDIDATE_READY);
        var manualView = awaitStatus(operator, unresolved.requestId(), FileParseRequestStatus.CANDIDATE_READY);
        awaitStatus(operator, newRequest, FileParseRequestStatus.CANDIDATE_READY);
        awaitStatus(otherApp, otherRequest, FileParseRequestStatus.CANDIDATE_READY);

        assertThat(manualView.stageTimeline().stream().filter(row -> "PREPARSE".equals(row.stageCode())))
                .singleElement().satisfies(row -> assertThat(row.status()).isEqualTo("SUCCEEDED"));
        assertThat(manualView.stageTimeline().stream().filter(row -> "ROUTE".equals(row.stageCode())))
                .extracting(FileParseStageTimelineView::status).containsExactlyInAnyOrder("CANCELLED", "SUCCEEDED");
        assertThat(unitsFor(operator, initial.requestId()))
                .extracting(unit -> unit.plan().profileVersionId())
                .containsExactlyInAnyOrder(installed.riverClassic(), installed.riverDigital(), installed.harborClassic());

        assertBindings(operator, initial.requestId(), firstVersion, null, null);
        assertBindings(operator, unresolved.requestId(), firstVersion, unresolvedGroup, open.checkpointId());
        assertBindings(operator, newRequest, newerVersion, null, null);
        assertBindings(otherApp, otherRequest, competingRelease, null, null);

        var automatic = candidatesFor(operator, initial.requestId());
        assertThat(automatic).hasSize(3);
        assertCandidate(automatic, installed.riverClassic(), "release-one paper", "12.30");
        assertCandidate(automatic, installed.riverDigital(), "digital receipt", "22.20");
        assertCandidate(automatic, installed.harborClassic(), "store", "4.15");
        var manual = candidatesFor(operator, unresolved.requestId());
        assertThat(manual).hasSize(2);
        assertCandidate(manual, installed.riverClassic(), "release-one confirmed", "99.01");
        assertCandidate(manual, installed.harborClassic(), "already matched", "2.70");
        assertCandidate(candidatesFor(operator, newRequest), installed.riverClassic(), "release-two fresh", "8.55");
        assertCandidate(candidatesFor(otherApp, otherRequest), otherInstalled.riverClassic(), "other-app isolated", "7.50");
        assertThat(unitsFor(otherApp, unresolved.requestId())).isEmpty();
        assertThat(unitsFor(otherTenant, unresolved.requestId())).isEmpty();
        assertCleanTrace(operator, unresolved.requestId(), "MEMO:confirmed", "release-one confirmed");

        acceptAll(operator, initial.requestId(), automatic);
        acceptAll(operator, unresolved.requestId(), manual);
        assertThat(business.adoptedMemos(operator)).containsExactlyInAnyOrder(
                "release-one paper", "digital receipt", "store", "release-one confirmed", "already matched");
        assertThat(business.adoptionCount()).isEqualTo(5);
        assertThat(business.adoptedMemos(otherApp)).isEmpty();
        assertThat(business.adoptedMemos(otherTenant)).isEmpty();
    }

    private InstalledProfiles installProfiles(SecurityContext operator) {
        Long riverClassic = publishTarget(operator, "river-classic", "narrative", "amount");
        Long riverDigital = publishTarget(operator, "river-digital", "remark", "finalAmount");
        Long harborClassic = publishTarget(operator, "harbor-classic", "description", "value");
        Long entryId = publish(operator, ENTRY_PROFILE, BankReceiptTestBusiness.ENTRY_HANDLER, List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.PREPARSE, BankReceiptTestBusiness.PROBE_PROCESSOR, Map.of()),
                stage(FileParseStageCode.ROUTE, "document.route",
                        Map.of("providerCode", business.code(), "providerVersion", business.version())),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of()),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of())),
                JSON.createObjectNode().put("type", "object"));
        return new InstalledProfiles(profileRepository.findVersionById(operator.appId(), entryId).orElseThrow(),
                riverClassic, riverDigital, harborClassic);
    }

    private Long publishTarget(SecurityContext operator, String code, String memoKey, String amountKey) {
        return publish(operator, BankReceiptTestBusiness.targetProfile(code), BankReceiptTestBusiness.HANDLER, List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                stage(FileParseStageCode.EXTRACT, "builtin.native-extract", Map.of()),
                stage(FileParseStageCode.CLEAN, "document.rule-clean", Map.of()),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/fields/" + memoKey, "target", "/memo", "type", "string", "required", true),
                        Map.of("source", "/fields/" + amountKey, "target", "/amount", "type", "decimal", "required", true))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules", Map.of(
                        "version", "1", "arrayPolicy", "APPEND", "collectAt", "/receipts"))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of())),
                JSON.readTree("""
                    {"type":"object","required":["receipts"],"properties":{"receipts":{"type":"array",
                      "items":{"type":"object","required":["memo","amount"],"properties":{
                        "memo":{"type":"string"},"amount":{"type":"number"}}}}}}
                    """));
    }

    private Long publish(SecurityContext operator, String code, String handler, List<Stage> definitions, JsonNode schema) {
        List<FileParseProfileDefinition.StageDefinition> stages = new ArrayList<>();
        for (Stage stage : definitions) {
            int weight = stages.size() + 1 == definitions.size() ? 101 - definitions.size() : 1;
            stages.add(new FileParseProfileDefinition.StageDefinition(stage.code(), stage.processor(),
                    stage.code() == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                    "local-only-v1", weight, false, stage.parameters()));
        }
        var created = profiles.create(operator, new FileParseProfileManagementApplicationService.CreateProfileCommand(
                code, code, handler,
                new FileParseProfileDefinition.InputPolicy(Set.of("application/json"), 1_048_576, 10, 1_000_000),
                stages, schema, new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)));
        return profiles.publishDraft(operator, new FileParseProfileManagementApplicationService.PublishDraftCommand(
                code, created.draftVersion().orElseThrow().rowVersionNo())).currentVersionId();
    }

    private SubmitBusinessFileParseCommand upload(SecurityContext operator, String caseId, List<Map<String, String>> documents) {
        business.openCase(operator, caseId);
        var inputs = new ArrayList<SubmitFileParseInputItemCommand>();
        for (Map<String, String> document : documents) {
            byte[] body = JSON.writeValueAsBytes(document);
            String filename = caseId + "-" + inputs.size() + ".json";
            var asset = files.directUpload(new DirectFileUploadCommand(operator, filename, "application/json", (long) body.length,
                    null, "receipt-fixture", BankReceiptTestBusiness.BUSINESS_TYPE, caseId, "INPUT",
                    FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, filename, new ByteArrayInputStream(body)));
            inputs.add(new SubmitFileParseInputItemCommand(asset.fileCode(), filename, asset.originalFilename(), asset.contentType(),
                    asset.sizeBytes(), asset.checksumSha256(), inputs.size(), FileParseInputSourceKind.BOUND_FILE));
        }
        return new SubmitBusinessFileParseCommand(operator, ENTRY_PROFILE, inputs,
                new FileParseBusinessReference(BankReceiptTestBusiness.BUSINESS_TYPE, caseId), caseId);
    }

    private FileParseRequestView awaitStatus(SecurityContext operator, Long requestId, FileParseRequestStatus status) {
        await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            scheduler.runDueJobs(25);
            var request = queries.get(operator, requestId);
            assertThat(request.status()).withFailMessage("request=%s status=%s issues=%s stages=%s",
                    requestId, request.status(), request.issues(), request.stageTimeline()).isEqualTo(status);
        });
        return queries.get(operator, requestId);
    }

    private List<FileParseUnitSnapshot> unitsFor(SecurityContext operator, Long requestId) {
        return units.findByRequest(new FileParseExecutionScope(operator.tenantId(), operator.appId(), requestId));
    }

    private void assertBindings(SecurityContext operator, Long requestId, ReleaseRef release,
                                Long manuallyResolvedGroup, Long checkpointId) {
        assertThat(unitsFor(operator, requestId)).isNotEmpty().allSatisfy(unit -> {
            assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
            var bound = unit.plan().routingBinding();
            assertThat(bound.releaseVersion()).isEqualTo(release.version());
            assertThat(bound.releaseDigest()).isEqualTo(release.digest());
            assertThat(bound.evidenceDigest()).matches("[0-9a-f]{64}");
            assertThat(bound.confirmationId()).isEqualTo(unit.plan().groupId().equals(manuallyResolvedGroup) ? checkpointId : null);
            var cleaning = bound.cleaning();
            assertThat(cleaning.path("version").asText()).isEqualTo(release.version());
            assertThat(cleaning.path("digest").asText()).isEqualTo(CanonicalJson.sha256Hex(cleaning.path("rules")));
        });
    }

    private List<FileParseCandidateItem> candidatesFor(SecurityContext operator, Long requestId) {
        return candidates.findByRequestId(operator.tenantId(), operator.appId(), requestId);
    }

    private static void assertCandidate(List<FileParseCandidateItem> results, Long profileId, String memo, String amount) {
        assertThat(results).filteredOn(candidate -> candidate.profileVersionId().equals(profileId)).singleElement()
                .satisfies(candidate -> {
                    assertThat(candidate.candidatePayload().at("/receipts/0/memo").asText()).isEqualTo(memo);
                    assertThat(candidate.candidatePayload().at("/receipts/0/amount").decimalValue()).isEqualByComparingTo(amount);
                });
    }

    private void assertCleanTrace(SecurityContext operator, Long requestId, String before, String after) {
        var clean = receipts.findByRequestId(operator.tenantId(), operator.appId(), requestId).stream()
                .filter(receipt -> receipt.stageCode() == FileParseStageCode.CLEAN
                        && receipt.status() == FileParseStageReceiptStatus.SUCCEEDED)
                .findFirst().orElseThrow();
        var traces = JSON.readTree(clean.stageOutput().payload()).at("/payload/transformationTraces");
        assertThat(traces.valueStream().filter(trace -> "/fields/narrative".equals(trace.path("sourcePointer").asText())))
                .singleElement().satisfies(trace -> {
            assertThat(trace.path("sourcePointer").asText()).isEqualTo("/fields/narrative");
            assertThat(trace.path("before").asText()).isEqualTo(before);
            assertThat(trace.path("after").asText()).isEqualTo(after);
            assertThat(trace.path("sourceRefs").size()).isPositive();
        });
    }

    private void acceptAll(SecurityContext operator, Long requestId, List<FileParseCandidateItem> found) {
        for (FileParseCandidateItem candidate : found) {
            var command = new AcceptFileParseCandidateItemCommand(operator, requestId, candidate.candidateItemId(),
                    candidate.versionNo(), candidate.candidateDigest(), candidate.candidatePayload());
            var accepted = reviews.acceptItem(command);
            assertThat(reviews.acceptItem(command).reviewId()).isEqualTo(accepted.reviewId());
        }
        assertThat(queries.get(operator, requestId).status()).isEqualTo(FileParseRequestStatus.ACCEPTED);
    }

    private SecurityContext operator(long app, long tenant, long user) throws SQLException {
        PlatformSchemaFixture.seedScope(dataSource, app, tenant);
        jdbc.update("""
                insert into sys_user (id,user_type,username,display_name,status,created_at,updated_at,
                  created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?,'INTERNAL',?,'Receipt test operator','ACTIVE',now(),now(),
                  'SYSTEM',null,'test:receipt-fixture','SYSTEM',null,'test:receipt-fixture',0)
                """, user, "receipt-operator-" + user);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)
                values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)
                on conflict (tenant_id,app_id) do nothing
                """, user + 1000, tenant, app);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now())
                """, user + 1001, user, tenant);
        var context = new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Receipt fixture", 1L),
                new AppContext(app, "app-" + app, "Receipt fixture", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, user, "Receipt test operator", "INTERNAL"), Set.of(), Set.of(),
                List.of(), null, Set.of(), Set.of(), "receipt-fixture", AuthenticationMethod.BEARER, user + 2000);
        var publisher = new SecurityContext(context.tenantContext(), context.appContext(), context.actor(), Set.of(),
                Set.of("messaging:connection:write", "messaging:connection:activate", "messaging:binding:write",
                        "messaging:binding:activate", "messaging:binding:default"), List.of(), context.traceId());
        PersistentMessagingPublicationFixture.configureKafkaDefault(application, publisher, "receipt-fixture");
        return context;
    }

    private static Stage stage(FileParseStageCode code, String processor, Map<String, Object> parameters) {
        return new Stage(code, processor, parameters);
    }

    private record Stage(FileParseStageCode code, String processor, Map<String, Object> parameters) { }

    private record InstalledProfiles(FileParseProfileVersion entry, Long riverClassic, Long riverDigital, Long harborClassic) { }
}
