package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import java.util.function.Function;

/** File/render I/O must finish before transact; callbacks contain only native/workspace metadata writes. */
public interface FileParseFlowArtifactAuthorityPort {
    FileParseFlowPublicationContext requireCurrent(FileParseFlowNodeLease lease);
    <T> T transact(FileParseFlowNodeLease lease,Function<FileParseFlowPublicationContext,T> publication);
}
