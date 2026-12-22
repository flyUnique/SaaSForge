package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.OcrLayoutBounds;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Composes only native verified G2 output-to-direct-source facts, in top-left normalized coordinates. */
final class FileParseDiagnosticGeometry {
    private FileParseDiagnosticGeometry() { }
    static FileParseDiagnosticViews.Geometry project(FileParseVerifiedDebugSource source, FileParseArtifact input,
            Integer frameWidth, Integer frameHeight, OcrLayoutBounds bounds, FileParseDebugTechnicalFile technical,
            List<FileParseDebugTechnicalFile> technicalFiles) {
        var steps = new ArrayList<FileParseDiagnosticViews.Step>();
        if (bounds == null || frameWidth == null || frameHeight == null) return unavailable(input, steps, "MISSING_NATIVE_GEOMETRY");
        FileParseAffineGeometry composed = null;
        Integer pageIndex = input.pageIndex();
        if (technical != null && technical.parentTechnicalFileId() != null) {
            var parent = technicalFiles.stream().filter(file -> file.id().equals(technical.parentTechnicalFileId())).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
            if (!parent.role().image() || parent.parentTechnicalFileId() != null || !parent.sourceArtifactId().equals(input.artifactId())
                    || !parent.sourceDigest().equals(input.checksumSha256()) || !technical.inputDigest().equals(parent.digest())
                    || !Objects.equals(parent.geometry(),technical.geometry()) || !parent.callDigest().equals(technical.callDigest())) throw invalid();
            composed = parent.geometry();
            if (composed.outputWidth() != frameWidth || composed.outputHeight() != frameHeight) throw invalid();
            pageIndex = parent.pageIndex() == null ? pageIndex : parent.pageIndex();
            steps.add(new FileParseDiagnosticViews.Step("DEBUG_RECIPE",input.artifactId(),null,parent.fileId(),input.checksumSha256(),
                    parent.digest(),parent.callDigest(),pageIndex,composed));
        } else if (technical != null && technical.geometry() != null) throw invalid();
        FileParseArtifact current = input;
        var seen = new HashSet<Long>();
        while (true) {
            if (!seen.add(current.artifactId()) || seen.size() > 64) throw invalid();
            final Long currentId = current.artifactId();
            var link = source.preprocess().stream().filter(item -> item.artifactId().equals(currentId)).findFirst().orElse(null);
            if (link == null) break;
            if (link.geometry() == null) return unavailable(current,steps,"PREPROCESS_GEOMETRY_UNAVAILABLE");
            var parent = artifact(source,link.sourceArtifactId());
            if (!link.plan().sourceArtifactId().equals(parent.artifactId()) || !link.plan().inputDigest().equals(parent.checksumSha256())) throw invalid();
            var matrix = link.geometry();
            if (composed == null && (matrix.outputWidth() != frameWidth || matrix.outputHeight() != frameHeight)) throw invalid();
            composed = composed == null ? matrix : matrix.compose(composed);
            steps.add(new FileParseDiagnosticViews.Step("PREPROCESS",parent.artifactId(),current.artifactId(),null,parent.checksumSha256(),
                    current.checksumSha256(),link.plan().recipe().digest(),link.plan().pageIndex(),matrix));
            if (link.plan().pageIndex() != null) pageIndex = link.plan().pageIndex();
            current = parent;
        }
        Integer width = current.width(), height = current.height();
        if (current.contentType().startsWith("image/")) {
            Long finalArtifactId = current.artifactId();
            var media = source.media().stream().filter(item -> item.artifactId().equals(finalArtifactId)).findFirst().orElse(null);
            if (media != null) { width = media.width(); height = media.height(); }
        } else if (current.contentType().equals("application/pdf") && composed != null && pageIndex != null) {
            width = composed.sourceWidth(); height = composed.sourceHeight();
        } else return unavailable(current,steps,"SOURCE_FRAME_UNAVAILABLE");
        if (width == null || height == null) return unavailable(current,steps,"SOURCE_DIMENSIONS_UNAVAILABLE");
        if (composed == null) {
            if (!width.equals(frameWidth) || !height.equals(frameHeight)) throw invalid();
        } else if (composed.sourceWidth() != width || composed.sourceHeight() != height) throw invalid();
        var points = new ArrayList<FileParseDiagnosticViews.Point>();
        for (double[] point : List.of(new double[]{bounds.left(),bounds.top()},new double[]{bounds.right(),bounds.top()},
                new double[]{bounds.right(),bounds.bottom()},new double[]{bounds.left(),bounds.bottom()})) {
            double[] pixels = {point[0]*frameWidth,point[1]*frameHeight};
            if (composed != null) pixels = composed.toSource(pixels[0],pixels[1]);
            points.add(new FileParseDiagnosticViews.Point(pixels[0]/width,pixels[1]/height));
        }
        return new FileParseDiagnosticViews.Geometry("SOURCE_NORMALIZED_TOP_LEFT",current.artifactId(),pageIndex,width,height,points,steps,null);
    }
    static FileParseArtifact artifact(FileParseVerifiedDebugSource source, Long id) {
        return source.artifacts().stream().filter(item -> item.artifactId().equals(id)).findFirst().orElseThrow(FileParseDiagnosticGeometry::invalid);
    }
    private static FileParseDiagnosticViews.Geometry unavailable(FileParseArtifact input, List<FileParseDiagnosticViews.Step> chain, String reason) {
        return new FileParseDiagnosticViews.Geometry("SOURCE_NORMALIZED_TOP_LEFT",input.artifactId(),input.pageIndex(),null,null,List.of(),chain,reason);
    }
    static IllegalArgumentException invalid() { return new IllegalArgumentException("FILE_PARSE_DIAGNOSTIC_PROOF_INVALID"); }
}
