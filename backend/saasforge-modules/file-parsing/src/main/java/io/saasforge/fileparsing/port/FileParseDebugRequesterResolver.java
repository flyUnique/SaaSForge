package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.security.SecurityContext;

/** Re-resolve the persisted debug requester through current IAM; never reconstruct saved permissions or a login. */
@FunctionalInterface
public interface FileParseDebugRequesterResolver {
    SecurityContext resolve(Scope scope, Long requestedBy);
}
