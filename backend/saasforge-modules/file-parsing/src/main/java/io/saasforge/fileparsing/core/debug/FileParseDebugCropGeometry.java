package io.saasforge.fileparsing.core.debug;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParsePixelRectangle;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Actual original/Debug image frame: retained region reference or configured technical rectangle, never an invented Region ID. */
public record FileParseDebugCropGeometry(Map<String,Object> input,Long regionId,String regionCode,int sourceWidth,int sourceHeight,
        FileParseNormalizedRectangle normalizedBounds) {
    public FileParseDebugCropGeometry {
        input=FileParseFlowContracts.values(input,4096);Objects.requireNonNull(normalizedBounds);
        if((regionId==null)==(regionCode==null))throw invalid();
        if(regionId!=null)FileParseFlowContracts.positiveId(regionId);
        else new io.saasforge.fileparsing.core.region.FileParseRegion(regionCode,normalizedBounds);
        boolean original=input.keySet().equals(Set.of("artifactId","checksumSha256"));
        boolean debug=input.keySet().equals(Set.of("debugTechnicalFileId","checksumSha256"));
        if(!original && !debug || !(input.get(original?"artifactId":"debugTechnicalFileId") instanceof String id)
                || !(input.get("checksumSha256") instanceof String digest))throw invalid();
        InternalIdStrings.requirePositive(id);FileParseFlowContracts.digest(digest);
        if(sourceWidth<1 || sourceHeight<1 || (long)sourceWidth*sourceHeight>40000000)throw invalid();
        normalizedBounds.toPixels(sourceWidth,sourceHeight);
    }
    public FileParsePixelRectangle pixelBounds() {return normalizedBounds.toPixels(sourceWidth,sourceHeight);}
    public void requireInput(Map<String,Object> reference,Integer width,Integer height,Map<String,Object> region) {
        if(!input.equals(reference) || !Integer.valueOf(sourceWidth).equals(width) || !Integer.valueOf(sourceHeight).equals(height)
                || (regionId!=null?!Map.of("regionId",regionId.toString()).equals(region):region!=null))throw invalid();
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_CROP_FRAME_INVALID");}
}
