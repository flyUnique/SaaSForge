package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import javax.imageio.ImageIO;
import tools.jackson.databind.json.JsonMapper;
import static io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.changed;

/** Bounded per-artifact verification; no payload cache or external resource resolution. */
final class FileParseDebugSourceBytes {
    private FileParseDebugSourceBytes() { }
    static void verifyDerivedImage(byte[] bytes,String contentType,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry,long maximumPixels) {
        try(var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);
            if(!readers.hasNext()) throw changed("DERIVED_CONTENT_TYPE");
            var reader=readers.next();
            try {
                reader.setInput(stream);
                if(!java.util.Set.of("image/png","image/jpeg").contains(contentType) || !("image/"+reader.getFormatName().toLowerCase(java.util.Locale.ROOT).replace("jpg","jpeg")).equals(contentType) || reader.getNumImages(true)!=1
                        || reader.getWidth(0)!=geometry.outputWidth() || reader.getHeight(0)!=geometry.outputHeight()
                        || (long)reader.getWidth(0)*reader.getHeight(0)>maximumPixels) throw changed("DERIVED_GEOMETRY");
            } finally { reader.dispose(); }
        } catch(IOException invalid) { throw changed("DERIVED_CONTENT_TYPE"); }
    }
    static io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Media verify(FileParseArtifact artifact, FileParseArtifactContent value) {
        byte[] bytes = value.bytes();
        Integer width = null, height = null, frames = null;
        if (!artifact.fileCode().equals(value.fileCode()) || !artifact.contentType().equals(value.contentType())
                || artifact.sizeBytes() != value.sizeBytes() || artifact.sizeBytes() != bytes.length
                || !artifact.checksumSha256().equals(value.checksumSha256()) || !artifact.checksumSha256().equals(Sha256Digests.bytes(bytes)))
            throw changed("CONTENT");
        if (artifact.contentType().startsWith("image/")) {
            try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) throw changed("CONTENT_TYPE");
                var reader = readers.next();
                try {
                    reader.setInput(stream);
                    String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                    String expected = "image/" + (format.equals("jpg") ? "jpeg" : format);
                    if (!expected.equals(artifact.contentType()) || reader.getNumImages(true) != 1) throw changed("CONTENT_FRAMES");
                    width = reader.getWidth(0); height = reader.getHeight(0); frames = 1;
                    if (artifact.width() != null && !Objects.equals(artifact.width(),reader.getWidth(0))
                            || artifact.height() != null && !Objects.equals(artifact.height(),reader.getHeight(0))) throw changed("CONTENT_GEOMETRY");
                } finally { reader.dispose(); }
            } catch (IOException e) { throw changed("CONTENT_TYPE"); }
        } else if (artifact.contentType().equals("application/pdf")) {
            if (bytes.length < 5 || !new String(bytes,0,5,StandardCharsets.US_ASCII).equals("%PDF-")) throw changed("CONTENT_TYPE");
            frames = new io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector().inspect(bytes,
                    new io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector.Policy(10000)).pageCount();
        } else if (artifact.contentType().equals("application/json")) {
            var node = io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(bytes);
            if (node == null || !node.isObject() && !node.isArray()) throw changed("CONTENT_TYPE");
        } else if (artifact.contentType().equals("application/zip")) {
            if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 3 || bytes[3] != 4) throw changed("CONTENT_TYPE");
        } else if (!java.util.Set.of("text/plain","text/csv").contains(artifact.contentType())) throw changed("CONTENT_TYPE_UNSUPPORTED");
        return new io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Media(artifact.artifactId(),artifact.checksumSha256(),artifact.contentType(),width,height,frames);
    }
}
