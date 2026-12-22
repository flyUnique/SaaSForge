package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Exact producer dispatch, with no fallback to another capability's ledger. */
public final class FileParseRemoteToolSources implements FileParseRemoteToolSourcePort {
    private final Map<VerifiedRemoteExecution.Producer,ProducerSource> sources;
    public FileParseRemoteToolSources(List<ProducerSource> sources) {
        var registered=new EnumMap<VerifiedRemoteExecution.Producer,ProducerSource>(VerifiedRemoteExecution.Producer.class);
        for(var source:sources) if(registered.putIfAbsent(Objects.requireNonNull(source.producer()),source)!=null)
            throw new IllegalArgumentException("REMOTE_TOOL_DUPLICATE_SOURCE_PRODUCER");
        this.sources=Map.copyOf(registered);
    }
    @Override public Optional<Stored> find(VerifiedRemoteExecution execution) {
        Objects.requireNonNull(execution); var source=sources.get(execution.producer());
        return source==null?Optional.empty():source.find(execution);
    }
}
