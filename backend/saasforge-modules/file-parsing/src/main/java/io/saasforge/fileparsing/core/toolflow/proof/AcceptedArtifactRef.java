package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Objects;

/** Returned only after the native result and actual workspace/File association have committed. */
public record AcceptedArtifactRef(FileParseFlowRunRef flow,ReferenceKind referenceKind,Long artifactId,NativeReference nativeReference,
        String nativePlanDigest,FileParseArtifactRole role,String fileCode,String contentType,long sizeBytes,String checksumSha256,
        Integer pageIndex,FileParseAffineGeometry geometry) {
    public enum ReferenceKind { PRODUCTION_ARTIFACT, DEBUG_TECHNICAL_FILE }
    public AcceptedArtifactRef {
        Objects.requireNonNull(flow);Objects.requireNonNull(referenceKind);Objects.requireNonNull(nativeReference);Objects.requireNonNull(role);
        artifactId=FileParseFlowContracts.positiveId(artifactId);nativePlanDigest=FileParseFlowContracts.digest(nativePlanDigest);
        fileCode=FileParseFlowContracts.text(fileCode,"accepted File reference");contentType=FileParseFlowContracts.text(contentType,"content type");
        checksumSha256=FileParseFlowContracts.digest(checksumSha256);
        if(sizeBytes<1 || sizeBytes>67108864 || pageIndex!=null && (pageIndex<0 || pageIndex>=10000))throw new IllegalArgumentException("invalid accepted artifact bounds");
    }
}
