package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParsePixelRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.region.FileParseRegionGeometry;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Detects and validates the complete bounded crop plan before any artifact is persisted. */
public final class FileParseRegionCropper {
    private final FileParseRegionDetectorRegistry registry;

    public FileParseRegionCropper(FileParseRegionDetectorRegistry registry) {
        this.registry = Objects.requireNonNull(registry);
    }

    public List<RegionCrop> detectAndCrop(FileParseRegionDetectionCommand command, Long rootArtifactId,
            FileParseRegionPolicy policy) {
        BufferedImage sourceImage = command.sourceImage();
        List<FileParseRegionGeometry> geometries = detectGeometries(command, rootArtifactId, policy);
        List<RegionCrop> result = new ArrayList<>();
        long totalBytes = 0;
        for (FileParseRegionGeometry geometry : geometries) {
            FileParsePixelRectangle bounds = geometry.pixelBounds();
            BufferedImage cropped = sourceImage.getSubimage(bounds.x(), bounds.y(), bounds.width(), bounds.height());
            byte[] bytes = FileParseRegionImageEncoder.encode(cropped, policy.maximumTotalBytes() - totalBytes);
            totalBytes += bytes.length;
            result.add(new RegionCrop(geometry, bytes));
        }
        return List.copyOf(result);
    }

    public List<FileParseRegionGeometry> detectGeometries(FileParseRegionDetectionCommand command, Long rootArtifactId,
            FileParseRegionPolicy policy) {
        BufferedImage sourceImage = command.sourceImage();
        if (command.sourceArtifact().sizeBytes() > policy.maximumSourceBytes()
                || (long) sourceImage.getWidth() * sourceImage.getHeight() > policy.maximumSourcePixels()) {
            throw new IllegalArgumentException("region source byte or pixel budget exceeded");
        }
        List<FileParseRegion> regions = registry.require(policy.detectorCode()).detect(command);
        if (regions == null || regions.size() > policy.maximumRegions()) {
            throw new IllegalArgumentException("region detector result exceeds count budget");
        }
        regions = List.copyOf(regions);
        if (regions.isEmpty() && policy.emptyResultPolicy() == FileParseRegionPolicy.EmptyResultPolicy.REJECT) {
            throw new IllegalArgumentException("region detector returned no regions");
        }
        Set<String> codes = new HashSet<>();
        Set<FileParsePixelRectangle> distinctPixels = new HashSet<>();
        List<FileParseRegionGeometry> geometries = new ArrayList<>();
        long totalPixels = 0;
        for (FileParseRegion region : regions) {
            FileParsePixelRectangle pixels = region.rectangle().toPixels(sourceImage.getWidth(), sourceImage.getHeight());
            if (!codes.add(region.regionCode()) || !distinctPixels.add(pixels)) {
                throw new IllegalArgumentException("duplicate region code or pixel rectangle");
            }
            // Pixel rounding may share an edge pixel for adjacent normalized grid cells; only geometric overlap is ambiguous.
            if (policy.overlapPolicy() == FileParseRegionPolicy.OverlapPolicy.REJECT && geometries.stream()
                    .anyMatch(existing -> existing.normalizedBounds().overlaps(region.rectangle()))) {
                throw new IllegalArgumentException("overlapping regions require explicit ALLOW policy");
            }
            if (pixels.pixels() > policy.maximumTotalPixels() - totalPixels) {
                throw new IllegalArgumentException("region pixel budget exceeded");
            }
            totalPixels += pixels.pixels();
            geometries.add(new FileParseRegionGeometry(rootArtifactId, command.sourceArtifact().artifactId(),
                    command.sourceArtifact().pageIndex(), sourceImage.getWidth(), sourceImage.getHeight(),
                    region.regionCode(), policy.detectorCode(), region.rectangle(), pixels));
        }
        return List.copyOf(geometries);
    }

    public record RegionCrop(FileParseRegionGeometry geometry, byte[] bytes) {
        public RegionCrop {
            Objects.requireNonNull(geometry);
            bytes = Arrays.copyOf(Objects.requireNonNull(bytes), bytes.length);
        }

        @Override
        public byte[] bytes() { return Arrays.copyOf(bytes, bytes.length); }
    }
}
