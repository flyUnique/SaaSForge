package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.Objects;

public record FileParseRegionDetectionCommand(FileParseProcessorContext context, FileParseArtifact sourceArtifact,
        BufferedImage sourceImage, Map<String, Object> options) {
    public FileParseRegionDetectionCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(sourceArtifact, "sourceArtifact must not be null");
        Objects.requireNonNull(sourceImage, "sourceImage must not be null");
        if (!context.tenantId().equals(sourceArtifact.tenantId())
                || !context.sourceAppId().equals(sourceArtifact.sourceAppId())
                || !context.requestId().equals(sourceArtifact.requestId())) {
            throw new IllegalArgumentException("region detector source scope differs from trusted context");
        }
        if (sourceArtifact.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE
                || sourceArtifact.pageIndex() == null || sourceArtifact.width() == null || sourceArtifact.height() == null
                || sourceArtifact.width() != sourceImage.getWidth() || sourceArtifact.height() != sourceImage.getHeight()) {
            throw new IllegalArgumentException("region detector requires a canonical page with matching dimensions");
        }
        if ((long) sourceImage.getWidth() * sourceImage.getHeight() > 40_000_000L) {
            throw new IllegalArgumentException("region source pixel ceiling exceeded");
        }
        sourceImage = copyImage(sourceImage);
        options = options == null ? Map.of() : JsonValues.immutableJsonMap(options, "region detector options");
    }

    @Override
    public BufferedImage sourceImage() {
        return copyImage(sourceImage);
    }

    private static BufferedImage copyImage(BufferedImage image) {
        return new BufferedImage(image.getColorModel(), image.copyData(null), image.isAlphaPremultiplied(), null);
    }
}
