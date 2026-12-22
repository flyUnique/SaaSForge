package io.saasforge.fileparsing.core.toolflow.runtime;

import java.util.Objects;

/** Only an otherwise current coordinator may yield after its short local control lease expires. */
public final class FileParseFlowCoordinationExpiredException extends RuntimeException {
    private final FileParseFlowRunRef run;
    private final FlowExecutionAuthority authority;

    public FileParseFlowCoordinationExpiredException(FileParseFlowRunRef run, FlowExecutionAuthority authority) {
        super("FLOW_COORDINATION_TICK_EXPIRED");
        this.run = Objects.requireNonNull(run);
        this.authority = Objects.requireNonNull(authority);
    }

    public boolean matches(FileParseFlowRunRef expectedRun, FlowExecutionAuthority expectedAuthority) {
        return run.equals(expectedRun) && authority.equals(expectedAuthority);
    }
}
