package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateView;

public interface DocumentTemplateSourcePort {

    byte[] load(DocumentTemplateView template);

    default byte[] loadPublishedVariables(PublishedDocumentVariableSource source) {
        return load(source.template());
    }
}
