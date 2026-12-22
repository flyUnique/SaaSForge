package io.saasforge.dataexchange.application.importing;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImportHandlerRegistryTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Long TEMPLATE_ID = 401L;
    private static final Long TEMPLATE_VERSION_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void installationContractDigestRequiresExplicitDeploymentVersionAndAllSupportedModes() {
        var v1 = new ImportHandlerRegistry(List.of(handlerSupporting("record-import", ImportCommitMode.ATOMIC, "v1")));
        var v2 = new ImportHandlerRegistry(List.of(handlerSupporting("record-import", ImportCommitMode.ATOMIC, "v2")));
        var changedModes = new ImportHandlerRegistry(List.of(handlerSupporting("record-import", ImportCommitMode.PARTIAL, "v1")));
        assertThat(v1.contractDigest("record-import")).hasSize(64).isNotEqualTo(v2.contractDigest("record-import"))
                .isNotEqualTo(changedModes.contractDigest("record-import"));
        assertThatThrownBy(() -> new ImportHandlerRegistry(List.of(handlerSupporting("record-import", ImportCommitMode.ATOMIC, " "))))
                .hasMessage("import handler contract version must be bounded and trimmed");
    }

    @Test
    void rejectsDuplicateHandlerCodes() {
        ImportHandler first = handlerSupporting("record-import", ImportCommitMode.ATOMIC);
        ImportHandler duplicate = handlerSupporting("record-import", ImportCommitMode.PARTIAL);

        assertThatThrownBy(() -> new ImportHandlerRegistry(List.of(first, duplicate)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate import handler");
    }

    @Test
    void strictTemplateCannotSubmitUntilHandlerAndCommitModeAreCompatible() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeTemplateVersion version = strictTemplateVersion(ImportCommitMode.PARTIAL);
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, TEMPLATE_VERSION_ID)).thenReturn(Optional.of(version));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID)).thenReturn(Optional.of(template()));
        ExchangeApprovalService service = new ExchangeApprovalService(
                mock(ExchangeDataSourceRepository.class),
                mock(ExchangeQueryRepository.class),
                templates,
                new SpreadsheetTemplateDefinitionValidator(
                        mock(io.saasforge.dataexchange.application.port.ExchangeFilePort.class),
                        mock(io.saasforge.dataexchange.application.port.SpreadsheetPort.class),
                        new tools.jackson.databind.json.JsonMapper(),
                        new ImportHandlerRegistry(List.of(handlerSupporting("record-import", ImportCommitMode.ATOMIC)))
                ),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.submit(
                admin(ExchangePermissionCodes.TEMPLATE_SUBMIT),
                ExchangeResourceType.TEMPLATE,
                TEMPLATE_VERSION_ID
        )).isInstanceOfSatisfying(
                DataExchangeJobException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_IMPORT_COMMIT_MODE_UNSUPPORTED")
        );
        verify(templates, never()).transitionVersion(any(), any(), any(), any());
    }

    private static ExchangeTemplate template() {
        return ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "record-import", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
    }

    private static ExchangeTemplateVersion strictTemplateVersion(ImportCommitMode commitMode) {
        return ExchangeTemplateVersion.draft(
                TEMPLATE_VERSION_ID,
                TEMPLATE_ID,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "sealed-template-file",
                null,
                "record-import",
                commitMode,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheetName\":\"Records\",\"headers\":[\"record_no\",\"status\"]}",
                1000,
                30,
                7001L,
                NOW.minusSeconds(30)
        );
    }

    private static ImportHandler handlerSupporting(String code, ImportCommitMode mode) {
        return handlerSupporting(code, mode, "fixture-v1");
    }

    private static ImportHandler handlerSupporting(String code, ImportCommitMode mode, String version) {
        return new ImportHandler() {
            @Override public String contractVersion() { return version; }

            @Override
            public String handlerCode() {
                return code;
            }

            @Override
            public Set<ImportCommitMode> supportedCommitModes() {
                return Set.of(mode);
            }

            @Override
            public ImportBatchValidationResult validateBatch(ImportContext context, ImportBatch batch) {
                return ImportBatchValidationResult.valid();
            }

            @Override
            public ImportBatchApplyResult applyBatch(ImportContext context, ImportBatch batch) {
                return ImportBatchApplyResult.applied(batch.size());
            }
        };
    }

    private static SecurityContext admin(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(permissions),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }
}
