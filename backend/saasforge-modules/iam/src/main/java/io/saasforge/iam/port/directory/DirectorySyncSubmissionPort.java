package io.saasforge.iam.port.directory;
import io.saasforge.iam.core.directory.DirectorySyncRun;
public interface DirectorySyncSubmissionPort { Long submit(DirectorySyncRun run); }
