package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;
import java.util.Objects;

/** Stored native output, awaiting current-authority publication; never itself a workspace source. */
public record PreparedNativeArtifact(FlowNodeRef preparedBy,Long preparedAttemptId,NativeReference nativeReference,String nativePlanDigest,
        Long sourceArtifactId,String sourceDigest,FileParseArtifactRole outputRole,String fileCode,String safeFilename,
        String contentType,long sizeBytes,String checksumSha256,Integer pageIndex,int outputOrder,FileParseAffineGeometry geometry,Map<String,Object> metadata) {
    public PreparedNativeArtifact {
        Objects.requireNonNull(preparedBy);Objects.requireNonNull(nativeReference);Objects.requireNonNull(outputRole);
        preparedAttemptId=FileParseFlowContracts.positiveId(preparedAttemptId);sourceArtifactId=FileParseFlowContracts.positiveId(sourceArtifactId);
        nativePlanDigest=FileParseFlowContracts.digest(nativePlanDigest);sourceDigest=FileParseFlowContracts.digest(sourceDigest);
        checksumSha256=FileParseFlowContracts.digest(checksumSha256);fileCode=FileParseFlowContracts.text(fileCode,"stored File reference");
        safeFilename=FileParseFlowContracts.text(safeFilename,"safe filename");contentType=FileParseFlowContracts.text(contentType,"content type");
        if(fileCode.length()>128 || safeFilename.length()>255 || contentType.length()>128 || sizeBytes<1 || sizeBytes>67108864
                || pageIndex!=null && (pageIndex<0 || pageIndex>=10000) || outputOrder<0 || outputOrder>=10000)
            throw new IllegalArgumentException("native artifact exceeds its bounded identity or output contract");
        if(contentType.startsWith("image/") && outputRole!=FileParseArtifactRole.ARCHIVE_MEMBER && geometry==null)
            throw new IllegalArgumentException("transformed image requires actual affine geometry");
        metadata=FileParseFlowContracts.values(metadata,262144);
    }
}
