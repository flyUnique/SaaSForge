package io.saasforge.dataexchange.application.template;

import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

public final class DirectWriteTemplateDefinitionValidator
        implements ExchangeTemplateDefinitionValidator {
    @Override
    public ArchivedExchangeFile prepareInstallationWorkbook(
            SecurityContext original, Long fileTenantId, ExchangeTemplate template,
            ExchangeTemplateVersion draft, ExchangeInstallationWorkbookSource source) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw ExchangeConfigurationException.stateConflict("installation workbook preparation cannot run in a transaction");
        if (source != null || draft.status() != ExchangeVersionStatus.DRAFT)
            throw ExchangeConfigurationException.stateConflict("installation workbook requires an allocated draft");
        validate(template, draft);
        return null;
    }

    @Override
    public void validateSealedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template, ExchangeTemplateVersion version,
            ArchivedExchangeFile expectedWorkbook) {
        if (version.status() != ExchangeVersionStatus.SEALED || expectedWorkbook != null)
            throw ExchangeConfigurationException.stateConflict("installation requires a sealed template candidate");
        validate(template, version);
    }

    @Override
    public void validatePublishedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template, ExchangeTemplateVersion version,
            ArchivedExchangeFile expectedWorkbook) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || version.status() != ExchangeVersionStatus.PUBLISHED
                    && version.status() != ExchangeVersionStatus.ARCHIVED
                || expectedWorkbook != null)
            throw ExchangeConfigurationException.stateConflict("restoration requires a published template version");
        validate(template, version);
    }

    @Override
    public void validate(ExchangeTemplate template, ExchangeTemplateVersion version) {
        if (version.processingMode() != ExchangeProcessingMode.DIRECT_WRITE) {
            throw ExchangeConfigurationException.spreadsheetAdapterUnavailable();
        }
        if (template.direction() != ExchangeDirection.EXPORT
                || version.queryVersionId() == null
                || version.templateFileCode() != null
                || version.importHandlerCode() != null
                || version.importCommitMode() != null
                || version.importExecutionMode() != null) {
            throw ExchangeConfigurationException.invalidDefinition(
                    "DIRECT_WRITE requires an export query and cannot carry import or template-file configuration"
            );
        }
    }
}
