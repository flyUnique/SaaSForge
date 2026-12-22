package io.saasforge.document.domain;

import java.util.Map;

/** Content-only document contract shared by current configuration and immutable publication snapshots. */
public interface DocumentTemplateView {
    Long id();
    Long appId();
    String templateCode();
    String templateVersion();
    String templateName();
    DocumentTemplateType templateType();
    DocumentTemplateSource source();
    String contentType();
    String checksumSha256();
    DocumentTemplateStatus status();
    Map<String, Object> configPayload();
    Long versionNo();
}
