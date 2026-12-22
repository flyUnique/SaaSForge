package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;

/** Server-produced origin, frozen in the native File intent before storage IO. */
public record FileParseDebugFlowFileMetadata(Long sourceArtifactId, String inputDigest, Long parentTechnicalFileId,
        FileParseAffineGeometry geometry, Integer pageIndex, io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference nativeSource, Map<String,Object> attributes, FileParseDebugMedia media) {
    public FileParseDebugFlowFileMetadata(Long sourceArtifactId,String inputDigest,Long parentTechnicalFileId,
            FileParseAffineGeometry geometry,Integer pageIndex,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference nativeSource,Map<String,Object> attributes) {
        this(sourceArtifactId,inputDigest,parentTechnicalFileId,geometry,pageIndex,nativeSource,attributes,null);
    }
    public FileParseDebugFlowFileMetadata {
        FileParseFlowContracts.positiveId(sourceArtifactId);
        FileParseFlowContracts.digest(inputDigest);
        if (parentTechnicalFileId!=null) FileParseFlowContracts.positiveId(parentTechnicalFileId);
        if (pageIndex!=null && (pageIndex<0 || pageIndex>=10000)) throw new IllegalArgumentException("DEBUG_FLOW_FILE_PAGE_INVALID");
        attributes=FileParseFlowContracts.values(attributes,32768);
    }
    public Long aiInvocationId() { return nativeSource!=null && "AI_INVOCATION".equals(nativeSource.kind())?nativeSource.id():null; }
}
