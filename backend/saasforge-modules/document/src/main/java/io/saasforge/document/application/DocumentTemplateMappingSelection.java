package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateMappingView;

import java.util.Objects;

public record DocumentTemplateMappingSelection(
        DocumentTemplateView template,
        DocumentTemplateMappingView mapping
) {

    public DocumentTemplateMappingSelection {
        Objects.requireNonNull(template, "template must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
    }
}
