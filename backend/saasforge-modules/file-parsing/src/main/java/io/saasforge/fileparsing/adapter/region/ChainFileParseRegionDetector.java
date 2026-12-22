package io.saasforge.fileparsing.adapter.region;

import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Only successful, valid, low-quality proposals permit progression to the next explicit mechanism. */
public final class ChainFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "strategy.chain";
    private final Supplier<FileParseRegionDetectorRegistry> registry;
    private final ObjectMapper mapper;
    private final FileParseArtifactPort artifacts;

    public ChainFileParseRegionDetector(Supplier<FileParseRegionDetectorRegistry> registry, ObjectMapper mapper, FileParseArtifactPort artifacts) {
        this.registry = Objects.requireNonNull(registry); this.mapper = Objects.requireNonNull(mapper); this.artifacts = Objects.requireNonNull(artifacts);
    }
    @Override public String detectorCode() { return DETECTOR_CODE; }

    @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        var options = command.options();
        RegionDetectorOptions.keys(options, "steps", "minimumRegions", "maximumRegions", "minimumCoverage", "maximumCoverage");
        if (!(options.get("steps") instanceof List<?> configured) || configured.isEmpty() || configured.size() > 4) {
            throw new IllegalArgumentException("detector chain requires one to four explicit steps");
        }
        int minimum = RegionDetectorOptions.integer(options, "minimumRegions", 1, 1, FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING);
        int maximum = RegionDetectorOptions.integer(options, "maximumRegions", FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING, 1, FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING);
        double minimumCoverage = RegionDetectorOptions.number(options, "minimumCoverage", 0, 0, 1);
        double maximumCoverage = RegionDetectorOptions.number(options, "maximumCoverage", 1, 0, 1);
        if (minimum > maximum || minimumCoverage > maximumCoverage) throw new IllegalArgumentException("detector chain quality range is invalid");
        var registered = Objects.requireNonNull(registry.get());
        List<Step> steps = new ArrayList<>();
        var codes = new HashSet<String>();
        for (Object item : configured) {
            if (!(item instanceof Map<?, ?> step)) throw new IllegalArgumentException("detector chain step must be an object");
            RegionDetectorOptions.keys(step, "detectorCode", "options");
            if (!(step.get("detectorCode") instanceof String code) || DETECTOR_CODE.equals(code) || !codes.add(code)) {
                throw new IllegalArgumentException("recursive or repeated detector chain step is forbidden");
            }
            Map<String, Object> parameters = Map.of();
            if (step.containsKey("options")) {
                if (!(step.get("options") instanceof Map<?, ?> values)) throw new IllegalArgumentException("detector step options must be an object");
                parameters = JsonValues.immutableJsonMap(values, "detector step options");
            }
            steps.add(new Step(registered.require(code), parameters));
        }
        command.context().requireWorkspaceWriter();
        List<Map<String, Object>> decisions = new ArrayList<>();
        for (Step step : steps) {
            var proposals = step.detector().detect(new FileParseRegionDetectionCommand(command.context(), command.sourceArtifact(),
                    command.sourceImage(), step.options()));
            if (proposals == null || proposals.size() > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
                throw new IllegalArgumentException("invalid detector result count");
            }
            proposals = List.copyOf(proposals);
            var regionCodes = new HashSet<String>();
            var pixels = new HashSet<>();
            double coverage = 0;
            for (int index = 0; index < proposals.size(); index++) {
                var region = proposals.get(index);
                if (!regionCodes.add(region.regionCode()) || !pixels.add(region.rectangle().toPixels(command.sourceArtifact().width(), command.sourceArtifact().height()))) {
                    throw new IllegalArgumentException("detector returned duplicate regions");
                }
                for (int previous = 0; previous < index; previous++) {
                    if (region.rectangle().overlaps(proposals.get(previous).rectangle())) throw new IllegalArgumentException("chain proposals must not overlap");
                }
                coverage += region.rectangle().width() * region.rectangle().height();
            }
            boolean selected = proposals.size() >= minimum && proposals.size() <= maximum && coverage >= minimumCoverage && coverage <= maximumCoverage + 1e-12;
            decisions.add(Map.of("detectorCode", step.detector().detectorCode(), "configurationDigest", CanonicalJson.sha256Hex(mapper.valueToTree(step.options())),
                    "regionCount", proposals.size(), "coverage", coverage, "selected", selected));
            if (selected) {
                RegionDetectionEvidence.store(command, DETECTOR_CODE, Map.of("decisions", decisions, "selectedDetectorCode", step.detector().detectorCode(),
                        "configurationDigest", CanonicalJson.sha256Hex(mapper.valueToTree(options)), "regions", proposals), mapper, artifacts);
                return proposals;
            }
        }
        RegionDetectionEvidence.store(command, DETECTOR_CODE, Map.of("decisions", decisions, "selectedDetectorCode", "", "regions", List.of(),
                "configurationDigest", CanonicalJson.sha256Hex(mapper.valueToTree(options))), mapper, artifacts);
        return List.of();
    }
    private record Step(FileParseRegionDetector detector, Map<String, Object> options) { }
}
