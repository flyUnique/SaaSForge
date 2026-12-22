package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.region.FileParseRegionGeometry;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;

public final class LocalCropPreprocessOperation implements FileParsePreprocessOperation {
    public static FileParsePreprocessIdentity descriptor() { return new FileParsePreprocessIdentity("local.image-crop", "1",
            FileParseImplementationDigests.of(LocalCropPreprocessOperation.class, FileParseRegionGeometry.class, io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry.class, FileParseAffineGeometry.class, FileParseImageNormalizer.class, PreprocessParameters.class, io.saasforge.fileparsing.adapter.region.FileParseRegionImageEncoder.class)); }
    @Override public FileParsePreprocessIdentity identity() { return descriptor(); }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        PreprocessParameters.keys(parameters, "geometry", "maxOutputBytes");
        long maximumBytes = PreprocessParameters.number(parameters, "maxOutputBytes", 67108864, 67108864);
        var geometry = FileParseRegionGeometry.fromSummary((Map<?, ?>) parameters.get("geometry"));
        return crop(input,geometry.sourceWidth(),geometry.sourceHeight(),geometry.pixelBounds(),maximumBytes,Map.of("geometry",geometry.toSummary()));
    }
    public Output executeDebug(Input input,io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry geometry,long maximumBytes) {
        if(maximumBytes<1 || maximumBytes>67108864)throw new IllegalArgumentException("crop byte budget");
        var metadata=io.saasforge.common.json.JsonContractSupport.strictMapper().convertValue(geometry,
                new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});
        return crop(input,geometry.sourceWidth(),geometry.sourceHeight(),geometry.pixelBounds(),maximumBytes,Map.of("debugGeometry",metadata));
    }
    /** Standalone rectangle is qualified against the actual input by its owner. */
    public Output executeStandalone(Input input,io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle rectangle,
            int width,int height,long maximumBytes,long maximumPixels) {
        if(maximumBytes<1 || maximumBytes>67108864)throw new IllegalArgumentException("TOOL_DEBUG_CROP_BYTE_LIMIT");
        var bounds=rectangle.toPixels(width,height);
        if((long)bounds.width()*bounds.height()>maximumPixels)throw new IllegalArgumentException("TOOL_DEBUG_PIXEL_LIMIT");
        return crop(input,width,height,bounds,maximumBytes,Map.of("rectangle",rectangle.toSummary()));
    }
    private static Output crop(Input input,int width,int height,io.saasforge.fileparsing.core.region.FileParsePixelRectangle bounds,long maximumBytes,Map<String,Object> provenance) {
        if ((long)width*height>40000000) throw new IllegalArgumentException("crop pixel budget");
        try {
            var image=ImageIO.read(new ByteArrayInputStream(input.bytes()));
            if(image==null || image.getWidth()!=width || image.getHeight()!=height)throw new IllegalArgumentException("crop geometry must match actual source dimensions");
            byte[] bytes;
            try {
                bytes=io.saasforge.fileparsing.adapter.region.FileParseRegionImageEncoder.encode(
                        image.getSubimage(bounds.x(),bounds.y(),bounds.width(),bounds.height()),maximumBytes);
            } catch(IllegalArgumentException error) {
                throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.BUDGET,"FILE_PARSE_REGION_BYTE_LIMIT",error);
            }
            var metadata=new java.util.LinkedHashMap<String,Object>(provenance);metadata.put("imageQuality",new FileParseImageNormalizer().quality(bytes));
            return new Output(bytes,"image/png",new FileParseAffineGeometry(width,height,bounds.width(),bounds.height(),1,0,0,1,bounds.x(),bounds.y()),metadata);
        } catch (IOException error) { throw new IllegalArgumentException("crop image cannot be decoded", error); }
    }
}
