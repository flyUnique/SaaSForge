package io.saasforge.fileparsing.application.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsePreprocessGeometryTest {
    @Test
    void mapsCropScaleAndQuarterTurnBackToOriginalPixels() {
        var crop = new FileParseAffineGeometry(100, 80, 20, 30, 2, 0, 0, 2, 10, 20);
        assertThat(crop.toSource(5, 8)).containsExactly(20, 36);
        var rotation = new FileParseAffineGeometry(20, 30, 30, 20, 0, 1, -1, 0, 20, 0);
        assertThat(rotation.toSource(4, 7)).containsExactly(13, 4);
        assertThat(crop.compose(rotation).toSource(4, 7)).containsExactly(36, 28);
        assertThatThrownBy(() -> new FileParseAffineGeometry(10, 10, 10, 10, 0, 0, 0, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void transformedImageCannotBeCertifiedWithoutItsGeometry() {
        var artifact = new io.saasforge.fileparsing.core.workspace.FileParseArtifact(1L,2L,3L,4L,null,5L,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,"image","image/png",10,
                "a".repeat(64),0,"page",10,10,true,true,java.util.Map.of(),"SYSTEM",null,"preprocess:1",java.time.Instant.EPOCH);
        assertThatThrownBy(() -> new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult(1L,"b".repeat(64),1,1,artifact,null,null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("geometry");
    }

}
