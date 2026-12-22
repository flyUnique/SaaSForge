package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.OcrLayoutBounds;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDiagnosticGeometryTest {
    @Test void composesCropScaleRotationIntoOriginalTopLeftCoordinates() {
        var original=artifact(1L,"image/png",200,100);
        var crop=artifact(2L,"image/png",100,80);
        var rotated=artifact(3L,"image/png",40,50);
        var source=source(List.of(original,crop,rotated),List.of(
                link(crop,original,new FileParseAffineGeometry(200,100,100,80,1,0,0,1,50,10)),
                link(rotated,crop,new FileParseAffineGeometry(100,80,40,50,0,-2,2,0,0,80))));
        var result=FileParseDiagnosticGeometry.project(source,rotated,40,50,new OcrLayoutBounds(.25,.2,.5,.4),null,List.of());
        assertThat(result.chain()).hasSize(2); assertThat(result.artifactId()).isEqualTo(1L);
        assertThat(result.polygon()).containsExactly(new FileParseDiagnosticViews.Point(.35,.7),new FileParseDiagnosticViews.Point(.35,.5),
                new FileParseDiagnosticViews.Point(.45,.5),new FileParseDiagnosticViews.Point(.45,.7));
    }
    @Test void missingNativeGeometryRemainsUnlocatableAndMalformedDimensionsReject() {
        var original=artifact(1L,"image/png",200,100); var source=source(List.of(original),List.of());
        assertThat(FileParseDiagnosticGeometry.project(source,original,200,100,null,null,List.of()).polygon()).isEmpty();
        assertThatThrownBy(() -> FileParseDiagnosticGeometry.project(source,original,100,100,new OcrLayoutBounds(0,0,.5,.5),null,List.of()))
                .hasMessage("FILE_PARSE_DIAGNOSTIC_PROOF_INVALID");
        assertThatThrownBy(() -> new FileParseAffineGeometry(100,100,10,10,Double.NaN,0,0,1,0,0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseAffineGeometry(100,100,10,10,0,0,0,0,0,0)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsForeignSourceAndCyclicAncestryInsteadOfIdentityFallback() {
        var original=artifact(1L,"image/png",100,100); var derived=artifact(2L,"image/png",100,100);
        var source=source(List.of(original,derived),List.of(link(derived,original,FileParseAffineGeometry.scale(100,100,100,100)),
                link(original,derived,FileParseAffineGeometry.scale(100,100,100,100))));
        assertThatThrownBy(() -> FileParseDiagnosticGeometry.project(source,derived,100,100,new OcrLayoutBounds(0,0,.5,.5),null,List.of()))
                .hasMessage("FILE_PARSE_DIAGNOSTIC_PROOF_INVALID");
    }
    private static FileParseArtifact artifact(Long id,String type,int width,int height) {
        var artifact=mock(FileParseArtifact.class); when(artifact.artifactId()).thenReturn(id); when(artifact.contentType()).thenReturn(type);
        when(artifact.width()).thenReturn(width); when(artifact.height()).thenReturn(height); when(artifact.pageIndex()).thenReturn(0);
        when(artifact.checksumSha256()).thenReturn(id.toString().repeat(64)); return artifact;
    }
    private static FileParseVerifiedDebugSource source(List<FileParseArtifact> artifacts,List<FileParseVerifiedDebugSource.Preprocess> links) {
        var source=mock(FileParseVerifiedDebugSource.class); when(source.artifacts()).thenReturn(artifacts); when(source.preprocess()).thenReturn(links);
        when(source.media()).thenReturn(List.of()); return source;
    }
    private static FileParseVerifiedDebugSource.Preprocess link(FileParseArtifact child,FileParseArtifact parent,FileParseAffineGeometry matrix) {
        Long parentId=parent.artifactId(); String parentDigest=parent.checksumSha256();
        var plan=mock(FileParsePreprocessPlan.class); when(plan.sourceArtifactId()).thenReturn(parentId); when(plan.inputDigest()).thenReturn(parentDigest);
        var recipe=mock(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.class); when(recipe.digest()).thenReturn("a".repeat(64)); when(plan.recipe()).thenReturn(recipe);
        return new FileParseVerifiedDebugSource.Preprocess(child.artifactId()+10,child.artifactId()+20,child.artifactId(),parent.artifactId(),plan,matrix);
    }
}
