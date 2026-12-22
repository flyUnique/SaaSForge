package io.saasforge.reporting.application.renderer;

import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ReportRendererCatalog {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportDigestService digests = new ReportDigestService();
    private final List<ReportRendererDefinition> definitions;
    private final Map<String, ReportRendererDefinition> byIdentity;

    public ReportRendererCatalog(List<ReportRendererContributor> contributors) {
        List<ReportRendererDefinition> collected = Objects.requireNonNull(contributors, "contributors").stream()
                .flatMap(contributor -> Objects.requireNonNull(contributor, "contributor").definitions().stream())
                .sorted(Comparator.comparing(ReportRendererDefinition::rendererKey)
                        .thenComparing(ReportRendererDefinition::contractVersion))
                .toList();
        Map<String, ReportRendererDefinition> identities = new LinkedHashMap<>();
        for (ReportRendererDefinition definition : collected) {
            String identity = identity(definition.rendererKey(), definition.contractVersion());
            if (identities.put(identity, definition) != null) {
                throw new IllegalStateException("duplicate report renderer " + identity);
            }
        }
        definitions = List.copyOf(collected);
        byIdentity = Map.copyOf(identities);
    }

    public Optional<ReportRendererDefinition> find(String rendererKey, String contractVersion) {
        return Optional.ofNullable(byIdentity.get(identity(rendererKey, contractVersion)));
    }

    public String contentDigest(String rendererKey, String contractVersion) {
        ReportRendererDefinition definition = find(rendererKey, contractVersion)
                .orElseThrow(() -> new IllegalArgumentException("report renderer contract is unavailable"));
        return digests.rendererDigest(canonicalJson.write(definition));
    }

    public boolean matchesContract(String rendererKey, String contractVersion, String expectedDigest) {
        return find(rendererKey, contractVersion).isPresent()
                && Objects.equals(expectedDigest, contentDigest(rendererKey, contractVersion));
    }

    public List<ReportRendererDefinition> definitions() {
        return definitions;
    }

    private static String identity(String rendererKey, String contractVersion) {
        return rendererKey + ":" + contractVersion;
    }
}
