package io.saasforge.audit.port;

import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditLogSearchCriteria;

import java.util.List;

public interface AuditLogRepository {

    void append(AuditLogRecord record);

    List<AuditLogRecord> findPage(AuditLogSearchCriteria criteria, int offset, int limit);

    long count(AuditLogSearchCriteria criteria);
}
