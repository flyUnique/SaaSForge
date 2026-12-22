package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.security.SecurityContext;
import java.util.Optional;

/** Persisted imported content is a normal business-bound File, including during request submission retries. */
public interface FileParseSourceIntakePort {
    Optional<FileParseSourceInputDescriptor> findExisting(SecurityContext context, FileParseSourceBinding binding, String idempotencyKey);
    FileParseSourceInputDescriptor create(CreateFileParseSourceInputCommand command);
}
