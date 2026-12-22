package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Control signal. The pipeline attaches the actual receipt only after its durable wait transition. */
public final class FileParseFlowPending extends RuntimeException {
    private final Instant nextRunAt;
    private final String reason;
    private final List<FileParseFlowRunRef> flows;
    private final Long receiptId;
    public FileParseFlowPending(Instant nextRunAt,String reason,List<FileParseFlowRunRef> flows) { this(nextRunAt,reason,flows,null); }
    private FileParseFlowPending(Instant nextRunAt,String reason,List<FileParseFlowRunRef> flows,Long receiptId) {
        super("FILE_PARSE_FLOW_WAIT",null,false,false);
        this.nextRunAt=Objects.requireNonNull(nextRunAt);this.reason=FileParseFlowContracts.text(reason,"flow wait reason");this.flows=List.copyOf(flows);this.receiptId=receiptId;
        if(!reason.matches("[A-Z][A-Z0-9_]{0,63}") || flows.isEmpty() || flows.size()>50000 || flows.stream().map(FileParseFlowRunRef::runId).distinct().count()!=flows.size()
                || flows.stream().anyMatch(ref -> !ref.scope().equals(flows.getFirst().scope())))throw new IllegalArgumentException("invalid owned Flow wait");
    }
    public Instant nextRunAt() { return nextRunAt; }
    public String reason() { return reason; }
    public List<FileParseFlowRunRef> flows() { return flows; }
    public Long receiptId() { return receiptId; }
    public FileParseFlowPending withReceipt(Long id) { return new FileParseFlowPending(nextRunAt,reason,flows,FileParseFlowContracts.positiveId(id)); }
}
