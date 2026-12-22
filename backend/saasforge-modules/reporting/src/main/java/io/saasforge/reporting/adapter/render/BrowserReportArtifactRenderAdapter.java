package io.saasforge.reporting.adapter.render;

import io.saasforge.reporting.application.export.RenderArtifactRequest;
import io.saasforge.reporting.application.export.RenderArtifactResult;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;

import java.util.Objects;

/** Bridges reporting's artifact contract to an explicitly configured browser renderer. */
public final class BrowserReportArtifactRenderAdapter implements ReportArtifactRenderPort {
    private final BrowserArtifactRenderer browser;

    public BrowserReportArtifactRenderAdapter(BrowserArtifactRenderer browser) {
        this.browser = Objects.requireNonNull(browser, "browser");
    }

    @Override public RenderArtifactResult render(RenderArtifactRequest request) {
        return browser.render(Objects.requireNonNull(request, "request"));
    }

    @FunctionalInterface
    public interface BrowserArtifactRenderer {
        RenderArtifactResult render(RenderArtifactRequest request);
    }
}
