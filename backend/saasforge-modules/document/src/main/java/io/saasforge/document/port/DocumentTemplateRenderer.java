package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateType;

import java.util.Map;

public interface DocumentTemplateRenderer {

    DocumentTemplateType templateType();

    byte[] render(DocumentTemplateView template, byte[] templateBytes, Map<String, String> fields);
}
