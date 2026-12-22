package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseDispatchScope;
import io.saasforge.fileparsing.port.FileParseStageOutput;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseStageReceiptRepository implements FileParseStageReceiptRepository {

    private final FileParseStageReceiptMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseStageReceiptRepository(FileParseStageReceiptMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override public Optional<io.saasforge.fileparsing.port.FileParseFlowOpenReceipt> findOpenFlow(Long tenant,Long app,Long request,Long job,FileParseStageCode stage) {
        var row=mapper.findOpenFlow(tenant,app,request,job,stage.name());if(row==null)return Optional.empty();
        var scope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(tenant,app);
        var flows=mapper.flowRunIds(tenant,app,request,row.id,job,row.requestGeneration).stream().map(id -> new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(scope,id)).toList();
        return Optional.of(new io.saasforge.fileparsing.port.FileParseFlowOpenReceipt(converter.toStageReceiptSnapshot(row),flows));
    }
    @Override public boolean deferFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> supplied,Instant next,String reason,Instant now) {
        var flows=List.copyOf(supplied);var receipt=fence.receipt();
        if(flows.isEmpty() || flows.size()>50000 || !next.isAfter(now) || reason==null || !reason.matches("[A-Z][A-Z0-9_]{0,63}")
                || flows.stream().map(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef::runId).distinct().count()!=flows.size()
                || flows.stream().anyMatch(ref -> !ref.scope().tenantId().equals(receipt.tenantId()) || !ref.scope().sourceAppId().equals(receipt.sourceAppId())))throw new IllegalArgumentException("invalid scoped Flow wait");
        var ids=flows.stream().map(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef::runId).toList();
        return mapper.deferFlowNodes(fence,ids,ids.size(),ids.getFirst(),converter.writeJsonValue(Map.of("reason","FLOW_NODES","waitReason",reason,"nextRunAt",next.toString())),now)==1;
    }
    @Override public void saveFlowStageOutput(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,FileParseStageOutput output,Instant now) {
        if(mapper.saveFlowStageOutput(fence,output,converter.writeJsonValue(output.safeContext()),now)!=1)throw new IllegalStateException("FLOW_OUTPUT_NOT_ACCEPTED");
    }
    @Override public boolean completeFlowNodes(io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,FileParseStageReceiptStatus status,String digest,Map<String,Object> refs,Map<String,Object> metrics,String error,boolean retryable,Instant now) {
        if(!List.of(FileParseStageReceiptStatus.SUCCEEDED,FileParseStageReceiptStatus.FAILED,FileParseStageReceiptStatus.WAITING_CONFIRMATION).contains(status))throw new IllegalArgumentException("invalid Flow receipt completion");
        return mapper.completeFlowNodes(fence,status.name(),digest,converter.writeJsonValue(refs),converter.writeJsonValue(metrics),error,retryable,now)==1;
    }

    @Override
    public void save(FileParseStageReceiptSnapshot receipt) {
        mapper.insert(converter.toStageReceiptEntity(receipt));
    }

    @Override
    public List<FileParseDispatchScope> findDispatchPendingScopes(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        return mapper.findDispatchPendingScopes(limit);
    }

    @Override
    public void saveStageOutput(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageOutput output
    ) {
        Objects.requireNonNull(output, "output must not be null");
        if (mapper.saveStageOutput(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(receiptId, "receiptId must not be null"),
                expectedVersionNo,
                output.requestGeneration(),
                output.stageAttempt(),
                output.payload(),
                output.payloadDigest(),
                output.schemaVersion(),
                converter.writeJsonValue(output.safeContext())
        ) != 1) {
            throw new IllegalStateException("stage output no longer accepts completion");
        }
    }

    @Override
    public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        return mapper.claimDispatchPending(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                limit
        ).stream().map(converter::toStageReceiptSnapshot).toList();
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> claimDispatchPendingById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    ) {
        return Optional.ofNullable(mapper.claimDispatchPendingById(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(receiptId, "receiptId must not be null")
                ))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findById(
            Long tenantId,
            Long sourceAppId,
            Long receiptId
    ) {
        return Optional.ofNullable(mapper.selectReceiptById(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(receiptId, "receiptId must not be null")
                ))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findPreparedByIdForUpdate(
            Long tenantId, Long sourceAppId, Long requestId, Long receiptId) {
        return Optional.ofNullable(mapper.selectPreparedByIdForUpdate(tenantId, sourceAppId, requestId, receiptId))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findLatestByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
        return Optional.ofNullable(mapper.selectLatestByRequestId(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(requestId, "requestId must not be null")
                ))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public List<FileParseStageReceiptSnapshot> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            List<Long> requestIds
    ) {
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        if (ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectLatestByRequestIds(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        ids
                ).stream()
                .map(converter::toStageReceiptSnapshot)
                .toList();
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findSuccessfulPreprocessPagePublication(
            FileParseStageReceiptSnapshot current, Long artifactId) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseStageReceiptEntity>()
                        .eq("tenant_id", current.tenantId())
                        .eq("source_app_id", current.sourceAppId())
                        .eq("request_id", current.requestId())
                        .eq("async_job_id", current.asyncJobId())
                        .eq("stage_code", FileParseStageCode.PREPROCESS.name())
                        .eq("execution_target", "IN_PROCESS")
                        .eq("status", FileParseStageReceiptStatus.SUCCEEDED.name())
                        .le("job_attempt", current.jobAttempt())
                        .lt("stage_order", current.stageOrder())
                        .lt("request_generation", current.requestGeneration())
                        .apply("jsonb_exists(output_artifact_refs->'createdArtifactIds', {0})", artifactId.toString())
                        .orderByDesc("request_generation")
                        .last("limit 1")))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public List<FileParseStageReceiptSnapshot> findByRequestId(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
        return mapper.selectList(new QueryWrapper<FileParseStageReceiptEntity>()
                        .eq("tenant_id", Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq("source_app_id", Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"))
                        .eq("request_id", Objects.requireNonNull(requestId, "requestId must not be null"))
                        .orderByAsc("stage_order")
                        .orderByAsc("stage_attempt")
                        .orderByAsc("id"))
                .stream()
                .map(converter::toStageReceiptSnapshot)
                .toList();
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> tryFindWaitingCallbackByIdForUpdate(Long tenantId, Long sourceAppId, Long receiptId) {
        return Optional.ofNullable(mapper.trySelectWaitingCallbackByIdForUpdate(tenantId, sourceAppId, receiptId))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findByStageAttempt(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            int stageAttempt
    ) {
        return Optional.ofNullable(mapper.selectByStageAttempt(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(requestId, "requestId must not be null"),
                        Objects.requireNonNull(stageCode, "stageCode must not be null").name(),
                        stageAttempt
                ))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public Optional<FileParseStageReceiptSnapshot> findByInvocationCodeForUpdate(
            Long tenantId,
            String invocationCode
    ) {
        return Optional.ofNullable(mapper.selectByInvocationCodeForUpdate(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        requireText(invocationCode, "invocationCode")
                ))
                .map(converter::toStageReceiptSnapshot);
    }

    @Override
    public boolean transitionDispatchPending(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            Instant dispatchedAt,
            String errorCode,
            boolean retryable,
            Map<String, Object> safeMetrics
    ) {
        return mapper.transitionDispatchPending(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(receiptId, "receiptId must not be null"),
                expectedVersionNo,
                Objects.requireNonNull(nextStatus, "nextStatus must not be null").name(),
                Objects.requireNonNull(dispatchedAt, "dispatchedAt must not be null"),
                errorCode,
                retryable,
                converter.writeJsonValue(safeMetrics == null ? Map.of() : safeMetrics)
        ) == 1;
    }

    @Override
    public boolean claimRemoteDispatchPublication(Long tenantId, Long sourceAppId, Long receiptId, long expectedVersionNo,
            Instant dispatchedAt, String dispatchReference, Long dispatchJobId, int dispatchAttempt) {
        return mapper.claimRemoteDispatchPublication(tenantId, sourceAppId, receiptId, expectedVersionNo, dispatchedAt,
                dispatchReference, dispatchJobId, dispatchAttempt) == 1;
    }

    @Override
    public boolean recordRemoteDispatchOutcome(Long tenantId, Long sourceAppId, Long receiptId, long expectedVersionNo,
            boolean acceptanceUnknown, String providerRequestId) {
        return mapper.recordRemoteDispatchOutcome(tenantId, sourceAppId, receiptId, expectedVersionNo,
                acceptanceUnknown, providerRequestId) == 1;
    }

    @Override
    public boolean transitionWaitingCallback(
            Long tenantId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            Map<String, Object> outputArtifactRefs,
            Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            Instant completedAt
    ) {
        return mapper.transitionWaitingCallback(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(receiptId, "receiptId must not be null"),
                expectedVersionNo,
                Objects.requireNonNull(nextStatus, "nextStatus must not be null").name(),
                outputDigest,
                converter.writeJsonValue(outputArtifactRefs == null ? Map.of() : outputArtifactRefs),
                converter.writeJsonValue(safeMetrics == null ? Map.of() : safeMetrics),
                errorCode,
                retryable,
                Objects.requireNonNull(completedAt, "completedAt must not be null")
        ) == 1;
    }

    @Override
    public boolean completePrepared(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageReceiptStatus nextStatus,
            String outputDigest,
            Map<String, Object> outputArtifactRefs,
            Map<String, Object> safeMetrics,
            String errorCode,
            boolean retryable,
            Instant completedAt
    ) {
        return mapper.completePrepared(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(receiptId, "receiptId must not be null"),
                expectedVersionNo,
                Objects.requireNonNull(nextStatus, "nextStatus must not be null").name(),
                outputDigest,
                converter.writeJsonValue(outputArtifactRefs == null ? Map.of() : outputArtifactRefs),
                converter.writeJsonValue(safeMetrics == null ? Map.of() : safeMetrics),
                errorCode,
                retryable,
                Objects.requireNonNull(completedAt, "completedAt must not be null")
        ) == 1;
    }

    @Override
    public boolean resolveWaitingConfirmation(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long asyncJobId,
            FileParseStageCode stageCode,
            int stageOrder,
            int stageAttempt,
            FileParseStageReceiptStatus nextStatus,
            Instant completedAt
    ) {
        FileParseStageReceiptStatus resolution = Objects.requireNonNull(
                nextStatus,
                "nextStatus must not be null"
        );
        if (resolution != FileParseStageReceiptStatus.SUCCEEDED
                && resolution != FileParseStageReceiptStatus.CANCELLED) {
            throw new IllegalArgumentException("waiting confirmation receipt can only be succeeded or cancelled");
        }
        return mapper.resolveWaitingConfirmation(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(requestId, "requestId must not be null"),
                Objects.requireNonNull(asyncJobId, "asyncJobId must not be null"),
                Objects.requireNonNull(stageCode, "stageCode must not be null").name(),
                stageOrder,
                stageAttempt,
                resolution.name(),
                Objects.requireNonNull(completedAt, "completedAt must not be null")
        ) == 1;
    }

    @Override
    public int cancelDispatchPendingByJob(
            Long tenantId,
            Long sourceAppId,
            Long asyncJobId,
            int jobAttempt,
            Instant now
    ) {
        return mapper.cancelDispatchPendingByJob(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(asyncJobId, "asyncJobId must not be null"),
                jobAttempt,
                Objects.requireNonNull(now, "now must not be null")
        );
    }

    @Override
    public int cancelActiveByRequest(Long tenantId, Long sourceAppId, Long requestId, Instant now) {
        return mapper.cancelActiveByRequest(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(requestId, "requestId must not be null"),
                Objects.requireNonNull(now, "now must not be null")
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
