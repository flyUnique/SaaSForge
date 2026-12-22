package io.saasforge.app;

import io.saasforge.apolloconfig.autoconfigure.ApolloConfigProperties;
import io.saasforge.apolloconfig.autoconfigure.ApolloConfigValidator;
import io.saasforge.app.iam.config.IamTenantAppInitializationAsyncSubmitter;
import io.saasforge.app.reporting.web.ReportDefinitionController;
import io.saasforge.app.reporting.web.ReportExecutionController;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.adapter.esign.ContractEsignEventListener;
import io.saasforge.reporting.adapter.file.ReportInternalArtifactBindingPolicy;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.adapter.messaging.ContractTemplatePreviewJobHandler;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.audit.adapter.event.AuditRecordEventListener;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.expression.aviator.provider.AviatorSafeV1Provider;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.iam.port.IamTenantAppInitializationTrigger;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Verify startup against the current persisted application and its actual module assembly.
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.esign.provider=noop",
                "saasforge.verification.code-secret=application-smoke-test-only-secret",
                "saasforge.redis.enabled=false",
                "saasforge.scheduled-task.bootstrap-enabled=false",
                "saasforge.credential.keyring.active-version=v1",
                "saasforge.credential.keyring.keys.v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        }
)
@Testcontainers
class SaaSForgeApplicationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired
    private EventPublisher eventPublisher;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditRecordEventListener auditRecordEventListener;

    @Autowired
    private ApolloConfigProperties apolloConfigProperties;

    @Autowired(required = false)
    private ApolloConfigValidator apolloConfigValidator;

    @Autowired
    private DocumentTemplateMappingResolver documentTemplateMappingResolver;

    @Autowired
    private DocumentTemplateSourcePort documentTemplateSourcePort;

    @Autowired
    private DocumentRenderApplicationService documentRenderApplicationService;

    @Autowired
    private List<DocumentTemplateRenderer> documentTemplateRenderers;

    @Autowired
    private List<InternalArtifactBindingPolicy> internalArtifactBindingPolicies;

    @Autowired
    private ContractSigningIdentityApplicationService contractSigningIdentityApplicationService;

    @Autowired
    private ContractTemplateApplicationService contractTemplateApplicationService;

    @Autowired
    private ContractTemplatePreviewApplicationService contractTemplatePreviewApplicationService;

    @Autowired
    private ReportInternalArtifactBindingPolicy reportInternalArtifactBindingPolicy;

    @Autowired
    private ContractPdfConversionPort contractPdfConversionPort;

    @Autowired
    private ContractPdfLayoutValidator contractPdfLayoutValidator;

    @Autowired
    private ContractPdfWorkflowMetrics contractPdfWorkflowMetrics;

    @Autowired
    private ContractTemplatePreviewJobHandler contractTemplatePreviewJobHandler;

    @Autowired
    private ContractApplicationService contractApplicationService;

    @Autowired
    private ContractGenerationApplicationService contractGenerationApplicationService;

    @Autowired
    private ContractSigningApplicationService contractSigningApplicationService;

    @Autowired
    private ContractGenerateJobHandler contractGenerateJobHandler;

    @Autowired
    private ContractEsignEventListener contractEsignEventListener;

    @Autowired
    private EsignProviderBindingApplicationService esignProviderBindingApplicationService;

    @Test
    void contextLoads() {
        assertThat(applicationContext.getBean(io.saasforge.credential.core.service.CredentialManagementService.class))
                .isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.credential.port.CredentialRepository.class)).isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.httpclient.port.HttpAuthenticationPort.class))
                .isInstanceOf(io.saasforge.app.credential.http.ManagedHttpAuthentication.class);
        assertThat(applicationContext.getBean(io.saasforge.app.credential.http.HttpProfileCredentialService.class)).isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.credential.core.service.OAuthTlsSupport.class)).isNotNull();
        assertThat(applicationContext.getBean(io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService.class)).isNotNull();
        assertThat(applicationContext.getBeansOfType(io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.class)).hasSize(3);
        assertThat(eventPublisher).isNotNull();
        assertThat(auditLogRepository).isNotNull();
        assertThat(auditRecordEventListener).isNotNull();
        assertThat(documentTemplateMappingResolver).isNotNull();
        assertThat(documentTemplateSourcePort).isNotNull();
        assertThat(documentRenderApplicationService).isNotNull();
        assertThat(documentTemplateRenderers)
                .extracting(DocumentTemplateRenderer::templateType)
                .containsExactlyInAnyOrder(
                        DocumentTemplateType.DOCX_TEXT,
                        DocumentTemplateType.PDF_ACROFORM
                );
        assertThat(apolloConfigProperties).isNotNull();
        assertThat(apolloConfigProperties.isEnabled()).isFalse();
        assertThat(apolloConfigValidator).isNotNull();
        assertThat(applicationContext.getBeansOfType(
                io.saasforge.app.notification.file.MessageTemplateFileMutationGuard.class)).hasSize(1);
        assertThat(contractSigningIdentityApplicationService).isNotNull();
        assertThat(contractTemplateApplicationService).isNotNull();
        assertThat(contractTemplatePreviewApplicationService).isNotNull();
        assertThat(ReflectionTestUtils.getField(contractTemplatePreviewApplicationService, "jobService"))
                .isNotNull();
        assertThat(reportInternalArtifactBindingPolicy).isNotNull();
        assertThat(internalArtifactBindingPolicies)
                .filteredOn(ReportInternalArtifactBindingPolicy.class::isInstance)
                .containsExactly(reportInternalArtifactBindingPolicy);
        assertThat(contractPdfConversionPort).isNotNull();
        assertThat(contractPdfLayoutValidator).isNotNull();
        assertThat(contractPdfWorkflowMetrics).isNotNull();
        assertThat(contractTemplatePreviewJobHandler).isNotNull();
        assertThat(contractApplicationService).isNotNull();
        assertThat(contractGenerationApplicationService).isNotNull();
        assertThat(contractSigningApplicationService).isNotNull();
        assertThat(contractGenerateJobHandler).isNotNull();
        assertThat(contractEsignEventListener).isNotNull();
        assertThat(esignProviderBindingApplicationService).isNotNull();
        assertThat(applicationContext.getBeanDefinitionNames())
                .noneMatch(name -> name.toLowerCase(java.util.Locale.ROOT)
                        .contains("channelonboardingcontractlegacy"));
        assertThat(applicationContext.getBean(ReportDefinitionController.class)).isNotNull();
        assertThat(applicationContext.getBean(ReportExecutionController.class)).isNotNull();
        assertThat(applicationContext.getBean(IamTenantAppInitializationAsyncSubmitter.class)).isNotNull();
        assertThat(applicationContext.getBean(IamTenantAppInitializationTrigger.class)).isNotNull();
        assertThat(applicationContext.getBeansOfType(ReportCanonicalJson.class)).hasSize(1);
    }

    @Test
    void assemblesExactAviatorSafeV1ExpressionProvider() {
        ExpressionEngineRegistry registry = applicationContext.getBean(ExpressionEngineRegistry.class);
        ExpressionEngineProvider provider = registry.require(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"));

        assertThat(provider).isInstanceOf(AviatorSafeV1Provider.class);
        assertThat(provider.descriptor().engineArtifactVersion()).isEqualTo("5.4.4");
        assertThat(applicationContext.getBeansOfType(ExpressionCompiler.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(ExpressionEvaluator.class)).hasSize(1);
    }

    @Test
    void assemblesRealDocumentVerificationAndPaymentApplicationServices() {
        assertThat(applicationContext.getBeansOfType(DocumentRenderApplicationService.class)).hasSize(1);
        assertThat(org.mockito.Mockito.mockingDetails(documentRenderApplicationService).isMock()).isFalse();
        var extraction = applicationContext.getBean(
                io.saasforge.document.application.DocumentTemplateVariableExtractionService.class);
        assertThat(org.mockito.Mockito.mockingDetails(extraction).isMock()).isFalse();
        var verification = applicationContext.getBean(
                io.saasforge.verification.application.VerificationApplicationService.class);
        assertThat(org.mockito.Mockito.mockingDetails(verification).isMock()).isFalse();
        assertThat(applicationContext.getBean(io.saasforge.verification.port.VerificationNotificationPort.class))
                .isInstanceOf(io.saasforge.verification.adapter.notification.NotificationVerificationNotificationPort.class);
        var payment = applicationContext.getBean(io.saasforge.payment.application.PaymentApplicationService.class);
        assertThat(org.mockito.Mockito.mockingDetails(payment).isMock()).isFalse();
        assertThat(ReflectionTestUtils.getField(payment, "successTransactions"))
                .isInstanceOfSatisfying(org.springframework.transaction.support.TransactionTemplate.class,
                        transaction -> assertThat(transaction.getTransactionManager()).isSameAs(
                                applicationContext.getBean(org.springframework.transaction.PlatformTransactionManager.class)));
    }
}
