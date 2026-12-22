package io.saasforge.messaging.asynctask.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.asynctask.core.AsyncJobMessageTarget;
import io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.security.ExecutionScope;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusAsyncJobMessageTargetRepository implements AsyncJobMessageTargetRepository {
    private static final tools.jackson.databind.json.JsonMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final AsyncJobMessageTargetMapper mapper;
    public MybatisPlusAsyncJobMessageTargetRepository(AsyncJobMessageTargetMapper mapper) { this.mapper=Objects.requireNonNull(mapper); }
    @Override public Optional<AsyncJobMessageTarget> find(ExecutionScope scope,Long tenantId,Long appId,Long jobId) {
        Objects.requireNonNull(scope).validate(tenantId,appId);
        var row=mapper.selectOne(Wrappers.lambdaQuery(AsyncJobMessageTargetEntity.class)
                .eq(AsyncJobMessageTargetEntity::getExecutionScope,scope.name()).eq(AsyncJobMessageTargetEntity::getTenantId,tenantId)
                .eq(appId!=null,AsyncJobMessageTargetEntity::getSourceAppId,appId).isNull(appId==null,AsyncJobMessageTargetEntity::getSourceAppId)
                .eq(AsyncJobMessageTargetEntity::getJobId,Objects.requireNonNull(jobId)));
        if (row==null) return Optional.empty();
        return Optional.of(new AsyncJobMessageTarget(row.getId(),ExecutionScope.valueOf(row.getExecutionScope()),row.getTenantId(),row.getSourceAppId(),row.getJobId(),
                new MessageTargetReference(new MetadataOwner(MetadataScope.valueOf(row.getBindingScope()),row.getBindingAppId(),null),row.getBindingRevisionId(),row.getConnectionId(),row.getConnectionRevisionId()),
                row.getTraceId(),row.getAcceptedAt()));
    }
    @Override public boolean hasDispatchedFrame(MessageEnvelope envelope) {
        return mapper.hasDispatchedFrame(envelope,
                JSON.writeValueAsString(MessageTransportHeaders.publisherHeaderIdentity(envelope.brokerType(), envelope.headers())),
                JSON.writeValueAsString(MessageTransportHeaders.mutableProtocolHeaders(envelope.brokerType())));
    }
    @Override public void insert(AsyncJobMessageTarget target) {
        Objects.requireNonNull(target);var row=new AsyncJobMessageTargetEntity();var ref=target.target();
        row.setId(target.id());row.setJobId(target.jobId());row.setExecutionScope(target.executionScope().name());row.setTenantId(target.tenantId());row.setSourceAppId(target.sourceAppId());
        row.setBindingScope(ref.bindingOwner().scope().name());row.setBindingAppId(ref.bindingOwner().appId());row.setBindingRevisionId(ref.bindingRevisionId());
        row.setConnectionId(ref.connectionId());row.setConnectionRevisionId(ref.connectionRevisionId());row.setTraceId(target.traceId());row.setAcceptedAt(target.acceptedAt());
        mapper.insert(row);
    }
}
