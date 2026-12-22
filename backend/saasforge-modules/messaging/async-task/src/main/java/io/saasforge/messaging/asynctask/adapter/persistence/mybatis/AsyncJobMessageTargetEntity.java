package io.saasforge.messaging.asynctask.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("messaging_async_job_target")
public class AsyncJobMessageTargetEntity {
    @TableId(type=IdType.ASSIGN_ID)
    private Long id;
    private Long jobId;
    private String executionScope;
    private Long tenantId;
    private Long sourceAppId;
    private String bindingScope;
    private Long bindingAppId;
    private Long bindingRevisionId;
    private Long connectionId;
    private Long connectionRevisionId;
    private String traceId;
    private Instant acceptedAt;
    public Long getId() { return id; }
    public void setId(Long value) { id=value; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long value) { jobId=value; }
    public String getExecutionScope() { return executionScope; }
    public void setExecutionScope(String value) { executionScope=value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId=value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { sourceAppId=value; }
    public String getBindingScope() { return bindingScope; }
    public void setBindingScope(String value) { bindingScope=value; }
    public Long getBindingAppId() { return bindingAppId; }
    public void setBindingAppId(Long value) { bindingAppId=value; }
    public Long getBindingRevisionId() { return bindingRevisionId; }
    public void setBindingRevisionId(Long value) { bindingRevisionId=value; }
    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId=value; }
    public Long getConnectionRevisionId() { return connectionRevisionId; }
    public void setConnectionRevisionId(Long value) { connectionRevisionId=value; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String value) { traceId=value; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public void setAcceptedAt(Instant value) { acceptedAt=value; }
}
