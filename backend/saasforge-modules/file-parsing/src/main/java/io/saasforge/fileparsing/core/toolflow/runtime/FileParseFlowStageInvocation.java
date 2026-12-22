package io.saasforge.fileparsing.core.toolflow.runtime;

/** Trusted current physical parent claim, separate from a reusable metadata admission and logical execution window. */
public record FileParseFlowStageInvocation(FileParseFlowAdmission admission,int parentJobAttempt,java.time.Instant coordinationStop) {
    public FileParseFlowStageInvocation(FileParseFlowAdmission admission,int parentJobAttempt) {this(admission,parentJobAttempt,null);}
    public FileParseFlowStageInvocation {
        java.util.Objects.requireNonNull(admission);
        if(parentJobAttempt<1)throw new IllegalArgumentException("captured parent Job attempt is required");
    }
}
