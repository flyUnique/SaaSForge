package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateType;

import java.util.List;

public interface DocumentTemplateVariableExtractor {

    boolean supports(DocumentTemplateType templateType);

    List<String> extract(byte[] templateBytes);
}
