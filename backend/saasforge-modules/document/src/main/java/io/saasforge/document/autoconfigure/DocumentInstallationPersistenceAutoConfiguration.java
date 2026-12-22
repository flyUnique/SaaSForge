package io.saasforge.document.autoconfigure;

import io.saasforge.document.adapter.persistence.jdbc.JdbcDocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = DocumentPersistenceAutoConfiguration.class, afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration")
@ConditionalOnBean(JdbcTemplate.class)
public class DocumentInstallationPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(DocumentTemplateInstallationRepository.class)
    DocumentTemplateInstallationRepository documentTemplateInstallationRepository(JdbcTemplate jdbc) {
        return new JdbcDocumentTemplateInstallationRepository(jdbc);
    }
}
