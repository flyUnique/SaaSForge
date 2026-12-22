package io.saasforge.fileparsing.core.toolflow.runtime;

public record AcceptedNodeResult(boolean accepted, Long attemptId, String resultDigest, String rejectionCode, java.time.Instant retryAt) {
    public AcceptedNodeResult {
        if(accepted && (attemptId==null || resultDigest==null || rejectionCode!=null) || !accepted && (rejectionCode==null || retryAt!=null)) throw new IllegalArgumentException("invalid node acceptance");
    }
    public static AcceptedNodeResult rejected() { return new AcceptedNodeResult(false,null,null,"FLOW_STALE_AUTHORITY",null); }
}
