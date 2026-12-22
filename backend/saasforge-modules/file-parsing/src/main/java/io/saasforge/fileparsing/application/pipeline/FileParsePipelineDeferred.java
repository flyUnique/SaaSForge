package io.saasforge.fileparsing.application.pipeline;

import java.time.Instant;

/** Only the orchestrator constructs this after its persisted pause receipt has been verified. */
public final class FileParsePipelineDeferred extends RuntimeException {
    private final Long receiptId;
    private final Instant nextRunAt;
    FileParsePipelineDeferred(Long receiptId, Instant nextRunAt) {
        super("FILE_PARSE_RESOURCE_WAIT"); this.receiptId = receiptId; this.nextRunAt = nextRunAt;
    }
    public Long receiptId() { return receiptId; }
    public Instant nextRunAt() { return nextRunAt; }
}
