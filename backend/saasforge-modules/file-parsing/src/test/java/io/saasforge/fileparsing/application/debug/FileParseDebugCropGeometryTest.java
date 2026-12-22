package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation;
import io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugCropGeometryTest {
    static final String HASH="a".repeat(64);
    final Map<String,Object> input=Map.of("debugTechnicalFileId","901","checksumSha256",HASH);
    @Test void cropBindsItsActualInputFrameAndDeclaredRegionWithoutFabricatingProductionGeometry() throws Exception {
        var geometry=new FileParseDebugCropGeometry(input,501L,null,2,3,new FileParseNormalizedRectangle(0,0,0.5,1));
        geometry.requireInput(input,2,3,Map.of("regionId","501"));
        var image=new java.awt.image.BufferedImage(2,3,java.awt.image.BufferedImage.TYPE_INT_RGB);var bytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",bytes);
        var result=new LocalCropPreprocessOperation().executeDebug(new FileParsePreprocessOperation.Input(bytes.toByteArray(),"image/png",0),geometry,1024);
        assertThat(result.geometry().sourceWidth()).isEqualTo(2);assertThat(result.geometry().sourceHeight()).isEqualTo(3);
        assertThat(result.geometry().outputWidth()).isEqualTo(1);assertThat(result.geometry().outputHeight()).isEqualTo(3);
        assertThat(result.metadata()).containsKey("debugGeometry").doesNotContainKey("geometry");
        assertThat(result.metadata().get("debugGeometry")).isInstanceOf(Map.class);
    }
    @Test void inputDigestDimensionsRegionAndReferenceTypeAreClosedBeforeCropping() {
        var geometry=new FileParseDebugCropGeometry(input,501L,null,2,3,new FileParseNormalizedRectangle(0,0,1,1));
        assertThatThrownBy(() -> geometry.requireInput(Map.of("debugTechnicalFileId","901","checksumSha256","b".repeat(64)),2,3,Map.of("regionId","501"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> geometry.requireInput(input,3,2,Map.of("regionId","501"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> geometry.requireInput(input,2,3,Map.of("regionId","502"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseDebugCropGeometry(Map.of("artifactId","401","debugTechnicalFileId","901","checksumSha256",HASH),501L,null,2,3,new FileParseNormalizedRectangle(0,0,1,1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
