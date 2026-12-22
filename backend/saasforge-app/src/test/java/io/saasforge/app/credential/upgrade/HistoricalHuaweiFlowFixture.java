package io.saasforge.app.credential.upgrade;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeOcrCall;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Starts from the durable prepared-stage boundary with actual Flow, Job, resource and native repositories. */
final class HistoricalHuaweiFlowFixture {
    private static final String SOURCE_DIGEST = "7".repeat(64);

    private HistoricalHuaweiFlowFixture() { }

    static void dispatchOriginal(ConfigurableApplicationContext app, JdbcTemplate jdbc, Long tenant,
            FileParseProfileVersion version, FileParseFlowPlan plan, FileParseOcrNativeTargets.Resolved resolved) {
        var prepared = prepare(app, jdbc, tenant, version, FileParseStageCode.EXTRACT);
        var scope = new FileParseFlowScope(tenant, version.appId());
        var clock = app.getBean(Clock.class);
        var jobs = app.getBean(AsyncJobRepository.class);
        var transactions = app.getBean(TransactionTemplate.class);
        var parent = prepared.parent();
        Long request = prepared.scope().requestId();
        Long receipt = prepared.receiptId();
        var target = Map.of("groupId", request.toString(), "profileVersionId", version.profileVersionId().toString(), "rootCode", "fixture");
        var source = Map.of("itemKey", "historical-page", "order", 0, "pageIndex", 0, "target", target,
                "source", Map.of("artifactId", id().toString(), "checksumSha256", SOURCE_DIGEST));
        var input = JsonContractSupport.strictMapper().valueToTree(Map.of("pages", List.of(source), "target", target));
        var owner = new FileParseFlowOwner.StageOwner(scope, request, plan.stageCode());
        var run = app.getBean(FileParseFlowRunRepository.class).freeze(owner, plan,
                new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                        FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE, version.profileVersionId(), null, null),
                        new FileParseFlowRuntimeRecords.Payload(input, 262144)),
                new FileParseFlowExecutionWindow(7, parent.jobId(), receipt, 1, parent.timeoutAt(), null, null, "async-job:" + parent.jobId()));
        var runRef = new FileParseFlowRunRef(scope, run.id());
        var nodes = app.getBean(FileParseFlowNodeRepository.class);
        String foreachPath = "body/steps/pages";
        var foreach = nodes.activate(runRef, foreachPath, FileParseFlowNodeIdentity.key(plan.digest(), foreachPath, Map.of()),
                null, null, null, plan.definition().body().children().getFirst().kind(), null, "async-job:" + parent.jobId());
        String toolPath = foreachPath + "/body";
        Long childJobId = id();
        var node = nodes.activate(runRef, toolPath, FileParseFlowNodeIdentity.key(plan.digest(), toolPath, Map.of("pages", "historical-page")),
                foreach.id(), "historical-page", 0, plan.definition().body().children().getFirst().children().getFirst().kind(),
                null, "async-job:" + parent.jobId());
        var child = claim(jobs, transactions, clock, scope, childJobId, FileParseFlowNodeAsyncJobHandler.JOB_TYPE,
                "FILE_PARSE_FLOW_NODE", node.id(), new FileParseFlowNodeJobPayload(run.id(), node.id()).toPayload(), parent.timeoutAt());
        assertThat(jdbc.update("""
                update file_parse_flow_node set current_job_id=?,updated_at=clock_timestamp(),version_no=version_no+1
                where tenant_id=? and source_app_id=? and flow_run_id=? and id=? and current_job_id is null
                """, child.jobId(), tenant, version.appId(), run.id(), node.id())).isEqualTo(1);
        var activeNode = nodes.find(new FlowNodeRef(runRef, node.id())).orElseThrow();
        var descriptor = plan.tools().stream().filter(tool -> tool.code().equals("document.ocr-extract")).findFirst().orElseThrow();
        var deadline = clock.instant().plusSeconds(8).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var authority = new FlowExecutionAuthority(7, run.generation(), parent.jobId(), 1, parent.timeoutAt(), child.jobId(), child.attempts(),
                null, null, SOURCE_DIGEST, descriptor.descriptorDigest(), deadline);
        var lease = nodes.claim(new FlowNodeRef(runRef, node.id()), authority, clock).orElseThrow();
        var resources = app.getBean(FileParseResourceAdmission.class);
        var context = FileParseResourceContext.forFlow(run, activeNode, child, "historical-ocr:" + node.id());
        var permit = resources.tryAcquire(context, resolved.resource(), deadline);
        var targetPin = resolved.target();
        var nativePlan = new NativeCallPlan("OCR_RECOGNITION", targetPin.executionProfile().code(), targetPin.executionProfile().version(),
                targetPin.bindingDigest(), SOURCE_DIGEST, "recognize", 1, deadline);
        var files = app.getBean(FileParseFlowArtifactAuthorityPort.class);
        var facts = app.getBean(OcrNativeRecognitionRepository.class);
        var operation = new NativeOcrCall(lease, new OcrNativeRecognitionCall.Source("controlled-historical-source", SOURCE_DIGEST, "image/png", 1, 1),
                targetPin, AsyncJobRequester.system(), facts, app.getBean(NativeOcrRecognitionService.class),
                () -> files.requireCurrent(lease),
                () -> new SynchronousOcrCommand(targetPin.recognitionType(), URI.create("https://images.example.test/historical.png"),
                        "historical.png", "image/png", 1, 1, "huawei", targetPin.executionProfile()));
        var fenced = new NativeCallOperation() {
            @Override public String nativeKind() { return operation.nativeKind(); }
            @Override public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant requiredGrant() {
                return operation.requiredGrant();
            }
            @Override public Preparation prepare(String identity, NativeCallPlan original) {
                var prepared = operation.prepare(identity, original);
                if (prepared.dispatchGranted()) resources.markNativeDispatched(permit, prepared.reference());
                return prepared;
            }
            @Override public void verify(FileParseFlowRuntimeRecords.NativeReference reference, String identity, NativeCallPlan original) {
                operation.verify(reference, identity, original);
            }
            @Override public NativeCallOutcome dispatch(FileParseFlowRuntimeRecords.NativeReference reference, NativeCallPlan original) {
                return operation.dispatch(reference, original);
            }
            @Override public NativeCallOutcome lookup(FileParseFlowRuntimeRecords.NativeReference reference, NativeCallPlan original) {
                return operation.lookup(reference, original);
            }
        };
        var nativeCalls = app.getBean(FileParseFlowNativeCallService.class);
        var returned = nativeCalls.execute(lease, nativePlan, fenced);
        assertThat(returned).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        assertThat(nativeCalls.execute(lease, nativePlan, fenced)).isEqualTo(returned);
        assertThat(resources.confirmNativeOutcome(permit, returned)).isTrue();
        assertThat(jdbc.queryForMap("""
                select native_ref_id,target_binding_digest from file_parse_flow_attempt where tenant_id=? and source_app_id=? and id=?
                """, tenant, version.appId(), lease.attemptId())).containsEntry("native_ref_id", returned.reference().id())
                .containsEntry("target_binding_digest", targetPin.bindingDigest());
        var fact = facts.find(tenant, version.appId(), returned.reference().id()).orElseThrow();
        assertThat(fact.state()).isEqualTo(OcrNativeRecognitionRepository.State.RETURNED);
        assertThat(fact.call().target()).isEqualTo(targetPin);
        assertThat(facts.find(tenant, 1L, fact.id())).isEmpty();
        assertThat(jdbc.queryForObject("""
                select outcome from ocr_native_provider_dispatch where tenant_id=? and source_app_id=? and job_id=?
                """, String.class, tenant, version.appId(), child.jobId())).isEqualTo("RETURNED");
    }

    static void assertProductionAdmissions(ConfigurableApplicationContext app, JdbcTemplate jdbc, Long tenant,
            FileParseProfileVersion version, FileParseFlowPlan initial, PostQualityConfiguration.Round repair) {
        assertUnitAdmission(app, jdbc, prepare(app, jdbc, tenant, version, FileParseStageCode.EXTRACT), version, initial, null);
        assertUnitAdmission(app, jdbc, prepare(app, jdbc, tenant, version, FileParseStageCode.BUSINESS_MATCH),
                version, repair.frozenFlow().plan(), repair);
    }

    private static void assertUnitAdmission(ConfigurableApplicationContext app, JdbcTemplate jdbc, Prepared prepared,
            FileParseProfileVersion version, FileParseFlowPlan expected, PostQualityConfiguration.Round repair) {
        var scope = prepared.scope();
        var clock = app.getBean(Clock.class);
        var now = clock.instant();
        var actorRef = "async-job:" + prepared.parent().jobId();
        var groupId = id();
        var artifactId = id();
        var preprocess = id();
        insertReceipt(jdbc, prepared, preprocess, FileParseStageCode.PREPROCESS, "builtin.preprocess", "1", artifactId, now);
        var group = new FileParseGroup(groupId, scope.tenantId(), scope.sourceAppId(), scope.requestId(),
                "historical-group", "DOCUMENT", 0, FileParseGroupState.CONFIRMED, null, Map.of(), 0,
                "SYSTEM", null, actorRef, now, "SYSTEM", null, actorRef, now);
        var artifact = new FileParseArtifact(artifactId, scope.tenantId(), scope.sourceAppId(), scope.requestId(), null, preprocess,
                FileParseArtifactRole.PREPROCESS_PAGE, "controlled-historical-source", "image/png", 1, SOURCE_DIGEST, 0,
                null, 1, 1, true, false, Map.of(), "SYSTEM", null, actorRef, now);
        var groupItem = new FileParseGroupItem(id(), scope.tenantId(), scope.sourceAppId(), scope.requestId(), groupId, artifactId,
                0, FileParseGroupItemRole.PAGE, "SYSTEM", null, actorRef, now);
        var groups = app.getBean(FileParseGroupRepository.class);
        groups.save(group);
        app.getBean(FileParseArtifactRepository.class).save(artifact);
        groups.replaceGroupItems(scope.tenantId(), scope.sourceAppId(), scope.requestId(), groupId, List.of(groupItem));

        var extract = version.stageConfig().getFirst();
        var units = app.getBean(FileParseExecutionUnitRepository.class);
        var json = JsonContractSupport.strictMapper();
        var unitPlan = new FileParseUnitPlan("root", groupId, List.of(artifactId), version.profileVersionId(), version.businessHandlerCode(),
                repair == null ? extract.processorCode() : "builtin.workspace-artifact-extract", extract.processorVersion(),
                repair == null ? extract.safeParameters() : Map.of(), SOURCE_DIGEST, null, FileParseUnitKind.ROOT, null);
        units.freeze(scope, unitPlan, 7, now);
        var unit = units.claim(scope, unitPlan.unitCode(), 7, now, prepared.parent().timeoutAt()).orElseThrow();
        if (repair != null) {
            var result = json.valueToTree(Map.of("value", 1));
            assertThat(units.complete(unit, result, CanonicalJson.sha256Hex(result), List.of(), clock.instant())).isTrue();
            var root = units.findById(scope, unit.unitId()).orElseThrow();
            var repairPlan = FileParseExpectedChildPlanner.originalRepair(root, repair, json);
            units.freeze(scope, repairPlan, 7, clock.instant());
            unit = units.claim(scope, repairPlan.unitCode(), 7, clock.instant(), prepared.parent().timeoutAt()).orElseThrow();
        }
        var request = app.getBean(FileParseRequestRepository.class)
                .findSnapshotById(scope.tenantId(), scope.sourceAppId(), scope.requestId()).orElseThrow();
        var workspace = new FileParseStageWorkspace(request, List.of(), List.of(artifact), List.of(group),
                List.of(groupItem), List.of(), List.of(), Optional.empty());
        var context = new FileParseProcessorContext(scope.tenantId(), scope.sourceAppId(), scope.requestId(),
                FileParseStageCode.EXTRACT, Map.of("asyncJobId", prepared.parent().jobId().toString(),
                        "stageAttempt", prepared.parent().attempts(), "_fileParseUnitId", unit.unitId().toString(),
                        "_fileParseUnitAttempt", unit.attempt(), "_fileParseUnitGeneration", Long.toString(unit.generation()),
                        "_fileParseUnitPlanDigest", CanonicalJson.sha256Hex(json.valueToTree(unit.plan()))),
                unit.plan().processorParameters(), workspace, null, prepared.receiptId());
        var admitted = app.getBean(FileParseProductionUnitFlowAdmission.class).prepare(context);
        assertThat(admitted.plan()).isEqualTo(expected);
        assertThat(admitted.input().definition().profileVersionId()).isEqualTo(version.profileVersionId());
        assertThat(admitted.owner()).isInstanceOfSatisfying(FileParseFlowOwner.UnitOwner.class, owner -> {
            assertThat(owner.purpose()).isEqualTo(repair == null ? FileParseFlowOwner.Purpose.INITIAL_EXTRACT : FileParseFlowOwner.Purpose.REPAIR);
            assertThat(owner.scope()).isEqualTo(new FileParseFlowScope(scope.tenantId(), scope.sourceAppId()));
        });
        if (repair == null) {
            // EXTRACT builds inputs through the Unit owner. The Stage owner reaches its stage-specific input check.
            assertThatThrownBy(() -> app.getBean(FileParseProductionStageAdmission.class).prepare(context))
                    .hasMessage("FLOW_STAGE_INPUT_UNAVAILABLE");
        }
    }

    private static Prepared prepare(ConfigurableApplicationContext app, JdbcTemplate jdbc, Long tenant,
            FileParseProfileVersion version, FileParseStageCode stageCode) {
        var clock = app.getBean(Clock.class);
        Long request = id();
        Long receipt = id();
        var scope = new FileParseExecutionScope(tenant, version.appId(), request);
        var parent = claim(app.getBean(AsyncJobRepository.class), app.getBean(TransactionTemplate.class), clock,
                new FileParseFlowScope(tenant, version.appId()), id(), "file-parsing.pipeline", "file_parse_request", request,
                Map.of("requestId", request.toString()), null);
        var stage = version.stageConfig().stream().filter(candidate -> candidate.stageCode() == stageCode).findFirst().orElseThrow();
        jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,business_handler_code,
                    input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,requested_by_type,requested_by_id,
                    created_at,version_no,current_stage_code)
                values (?,?,?,?,?,?,?,'controlled-historical-source',?,'FIXTURE',?, ?,?,'PROCESSING','SYSTEM',null,?,7,?)
                """, request, tenant, version.appId(), version.profileId(), version.profileVersionId(), version.profileCode(),
                version.businessHandlerCode(), SOURCE_DIGEST, request.toString(), parent.jobId(), "old-flow:" + request,
                Timestamp.from(clock.instant()), stageCode.name());
        var prepared = new Prepared(scope, parent, receipt);
        insertReceipt(jdbc, prepared, receipt, stageCode, stage.processorCode(), stage.processorVersion(), null, clock.instant());
        return prepared;
    }

    private static void insertReceipt(JdbcTemplate jdbc, Prepared prepared, Long receipt, FileParseStageCode stage,
            String processor, String processorVersion, Long artifactId, Instant now) {
        var scope = prepared.scope();
        boolean completed = artifactId != null;
        var refs = completed ? Map.of("createdArtifactIds", List.of(artifactId.toString())) : Map.of();
        var json = JsonContractSupport.strictMapper();
        jdbc.update("""
                insert into file_parse_stage_receipt(id,tenant_id,source_app_id,request_id,async_job_id,stage_code,stage_order,
                    processor_code,processor_version,stage_attempt,job_attempt,stage_idempotency_key,execution_target,status,input_digest,
                    input_artifact_refs,output_artifact_refs,safe_metrics,retryable,created_at,completed_at,version_no,request_generation)
                values (?,?,?,?,?,?,?,?,?,1,1,?,'IN_PROCESS',?,?,'{}',?::jsonb,'{}',false,?,?,0,7)
                """, receipt, scope.tenantId(), scope.sourceAppId(), scope.requestId(), prepared.parent().jobId(), stage.name(), stage.ordinal() + 1,
                processor, processorVersion, CanonicalJson.sha256Hex(json.valueToTree(receipt)), completed ? "SUCCEEDED" : "PREPARED",
                SOURCE_DIGEST, json.valueToTree(refs).toString(), Timestamp.from(now), completed ? Timestamp.from(now) : null);
    }

    private record Prepared(FileParseExecutionScope scope, AsyncJob parent, Long receiptId) { }

    private static AsyncJob claim(AsyncJobRepository jobs, TransactionTemplate transactions, Clock clock, FileParseFlowScope scope,
            Long jobId, String type, String bizType, Long biz, Map<String, Object> payload, Instant parentDeadline) {
        var now = clock.instant();
        var timeout = parentDeadline == null ? Duration.ofMinutes(2) : Duration.between(now, parentDeadline);
        var job = AsyncJob.create(scope.tenantId(), scope.sourceAppId(), jobId, type, bizType, biz.toString(), payload,
                3, type + ":" + biz, AsyncJobTriggerMode.THREAD, 0, timeout, "historical-huawei-flow", now);
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(jobId, clock.instant()).orElseThrow();
        });
    }

    private static Long id() { return MybatisPlusIdGenerator.nextId(); }
}
