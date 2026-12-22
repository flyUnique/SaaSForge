package io.saasforge.reporting.application.renderer;

import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;

import java.util.List;

public interface ReportRendererContributor {

    List<ReportRendererDefinition> definitions();
}
