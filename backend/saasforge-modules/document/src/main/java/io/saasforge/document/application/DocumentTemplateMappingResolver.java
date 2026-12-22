package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateView;

public interface DocumentTemplateMappingResolver {

    DocumentTemplateView resolveTemplate(Long appId, String templateCode, String templateVersion);

    DocumentTemplateMappingSelection resolve(
            Long appId,
            String templateCode,
            String templateVersion,
            String mappingCode
    );
}
