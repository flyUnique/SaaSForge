package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateMapping;

import java.util.Optional;
import java.util.List;

public interface DocumentTemplateMappingRepository {

    Optional<DocumentTemplateMapping> findActive(Long appId, Long templateId, String mappingCode);

    Optional<DocumentTemplateMapping> findActiveById(Long appId, Long templateId, Long mappingId);

    List<DocumentTemplateMapping> findActiveByAppIdAndTemplateId(Long appId, Long templateId);

    List<DocumentTemplateMapping> findByAppIdAndTemplateId(Long appId, Long templateId);

    Optional<DocumentTemplateMapping> findById(Long appId, Long templateId, Long mappingId);

    void save(DocumentTemplateMapping mapping);

    boolean delete(Long appId, Long templateId, Long mappingId, long expectedVersionNo);

    void deleteByTemplate(Long appId, Long templateId);
}
