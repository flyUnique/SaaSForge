package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.security.SecurityContext;

import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

public interface ExchangeTemplateDefinitionValidator {
    ArchivedExchangeFile prepareInstallationWorkbook(
            SecurityContext original, Long fileTenantId, ExchangeTemplate template,
            ExchangeTemplateVersion draft, ExchangeInstallationWorkbookSource source);

    void validatePublishedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template, ExchangeTemplateVersion version,
            ArchivedExchangeFile expectedWorkbook);

    void validate(ExchangeTemplate template, ExchangeTemplateVersion version);

    /** Checks the exact target stamp and frozen bytes; it never rewrites or re-stamps sealed content. */
    void validateSealedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template, ExchangeTemplateVersion version,
                                ArchivedExchangeFile expectedWorkbook);
}
