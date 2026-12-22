package io.saasforge.notification.port;

import java.util.List;

public interface NotificationHttpRetentionPort {
    void lockJobs(Long appId,Long tenantId,List<Long> requestIds);
    void deleteKnownFacts(Long appId,Long tenantId,List<Long> requestIds);

    static NotificationHttpRetentionPort none() {
        return new NotificationHttpRetentionPort() {
            public void lockJobs(Long appId,Long tenantId,List<Long> requestIds) { }
            public void deleteKnownFacts(Long appId,Long tenantId,List<Long> requestIds) { }
        };
    }
}
