package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplate;

import java.util.Optional;
import java.util.List;

public interface DocumentTemplateRepository {

    Optional<DocumentTemplate> findActive(Long appId, String templateCode, String templateVersion);

    Optional<DocumentTemplate> findActiveById(Long appId, Long templateId);

    List<DocumentTemplate> findActiveByAppId(Long appId);

    Optional<DocumentTemplate> findById(Long appId, Long templateId);

    List<DocumentTemplate> findByAppId(Long appId);

    void save(DocumentTemplate template);

    boolean delete(Long appId, Long templateId, long expectedVersionNo);
}
