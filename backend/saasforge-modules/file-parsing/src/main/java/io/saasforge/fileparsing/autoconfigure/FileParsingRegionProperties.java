package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.region.HttpRegionService;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.util.List;

/** Server registrations are scoped by App and exact version; Profile options only select them. */
@ConfigurationProperties("saasforge.file-parsing.regions")
public record FileParsingRegionProperties(List<HttpRegionService> services) {
    public FileParsingRegionProperties { services = services == null ? List.of() : List.copyOf(services); }
}
