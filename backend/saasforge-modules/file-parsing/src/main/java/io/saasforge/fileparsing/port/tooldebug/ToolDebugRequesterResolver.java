package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.security.SecurityContext;

/** Current IAM lookup of a persisted requester; never constructs a worker login session. */
@FunctionalInterface
public interface ToolDebugRequesterResolver {
    SecurityContext resolve(ToolDebugScope scope);
}
