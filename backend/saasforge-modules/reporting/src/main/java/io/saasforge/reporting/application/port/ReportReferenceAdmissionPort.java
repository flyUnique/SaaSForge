package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

/** Locks a native version's dependency closure before accepting a new durable reference. */
@FunctionalInterface
public interface ReportReferenceAdmissionPort {
    void lockAndVerify(SecurityContext context, Long reportVersionId);
}
