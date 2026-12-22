package io.saasforge.metadatachange.core;

import java.util.List;

public record MetadataComparison(Long leftId, Long rightId, boolean compatible, List<Difference> differences) {
    public MetadataComparison { differences = List.copyOf(differences); }
    public record Difference(String path, String beforeJson, String afterJson) { }
}
