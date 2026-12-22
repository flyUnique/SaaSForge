package io.saasforge.iam.port.directory;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
/** App adapter verifies the current durable job, not the supplied payload. */
public interface DirectoryExecutionAuthority { void requireCurrent(DirectorySyncExecution execution); }
