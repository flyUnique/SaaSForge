package io.saasforge.audit.port;
import io.saasforge.audit.event.AuditRecordEvent;
/** Synchronous audit append participating in the caller's write transaction. */
public interface AuditRecordWriter { void append(AuditRecordEvent event); }
