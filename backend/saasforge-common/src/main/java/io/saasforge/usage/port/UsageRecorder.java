package io.saasforge.usage.port;
import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.UsageCompletion;
public interface UsageRecorder {
    void append(UsageRecord record);
    boolean complete(Long sourceAppId, Long tenantId, Long recordId, UsageCompletion completion);
}
