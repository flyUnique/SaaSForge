package io.saasforge.fileparsing.application.toolflow.proof;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/** One independently owned proof implementation per actual execution-owner protocol. */
public final class FileParseFlowProofMetadataRegistry implements FileParseFlowProofMetadataPort {
    private final Map<FileParseFlowOwner.Kind, FileParseFlowProofMetadataPort> sources;
    public FileParseFlowProofMetadataRegistry(Collection<Registration> registrations) {
        var selected = new EnumMap<FileParseFlowOwner.Kind, FileParseFlowProofMetadataPort>(FileParseFlowOwner.Kind.class);
        for (var registration : registrations) for (var owner : registration.owners()) {
            if (selected.putIfAbsent(owner, registration.source()) != null) throw new IllegalArgumentException("FLOW_OWNER_PROOF_AMBIGUOUS");
        }
        sources = Map.copyOf(selected);
    }
    @Override public boolean supports(FileParseFlowOwner.Kind kind) { return sources.containsKey(kind); }
    @Override public void verifyOwner(FileParseFlowRuntimeRecords.FlowRunSnapshot run) { source(run).verifyOwner(run); }
    @Override public Session open(FileParseFlowProofRepository.Snapshot snapshot, FileParseFlowPlan plan) {
        return source(snapshot.run()).open(snapshot, plan);
    }
    private FileParseFlowProofMetadataPort source(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        var source = sources.get(run.owner().kind());
        if (source == null) throw new IllegalArgumentException("FLOW_OWNER_PROOF_UNAVAILABLE");
        return source;
    }
}
