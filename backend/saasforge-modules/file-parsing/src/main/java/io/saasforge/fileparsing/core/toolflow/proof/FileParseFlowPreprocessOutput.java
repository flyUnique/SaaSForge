package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;

/** Reserved before File storage, so a lost response cannot reset its bytes/pixels or authorize another store. */
public record FileParseFlowPreprocessOutput(String contentType,long sizeBytes,String checksumSha256,FileParseAffineGeometry geometry,Map<String,Object> metadata) {
    public FileParseFlowPreprocessOutput {
        contentType=FileParseFlowContracts.text(contentType,"native output type");checksumSha256=FileParseFlowContracts.digest(checksumSha256);
        if(sizeBytes<1 || sizeBytes>67108864)throw new IllegalArgumentException("native output byte limit");
        metadata=FileParseFlowContracts.values(metadata,262144);
    }
    public long pixels() {return geometry==null?0:Math.multiplyExact((long)geometry.outputWidth(),geometry.outputHeight());}
}
