package io.saasforge.document.autoconfigure;

import io.saasforge.document.adapter.docx.DocxTextDocumentTemplateRenderer;
import io.saasforge.document.adapter.docx.PoiDocxTextTemplateRenderAdapter;
import io.saasforge.document.application.DocumentFieldMappingService;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.application.DocumentTemplateFileMutationGuard;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.document.port.DocxTextTemplateRenderPort;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentRuntimeAutoConfigurationTest {
    @Test
    void anotherFormatExtractorDoesNotDisableNativeDocxExtraction() {
        var other=new io.saasforge.document.port.DocumentTemplateVariableExtractor() {
            public boolean supports(io.saasforge.document.domain.DocumentTemplateType type) { return type==io.saasforge.document.domain.DocumentTemplateType.PDF_ACROFORM; }
            public java.util.List<String> extract(byte[] bytes) { return java.util.List.of("pdf-field"); }
        };
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentRuntimeAutoConfiguration.class, DocumentRenderingAutoConfiguration.class))
                .withBean("pdfAcroFormTemplateVariableExtractor",io.saasforge.document.port.DocumentTemplateVariableExtractor.class,()->other)
                .run(context -> {
                    assertThat(context.getBeansOfType(io.saasforge.document.port.DocumentTemplateVariableExtractor.class)).hasSize(2);
                    assertThat(context.getBean("docxTextTemplateVariableExtractor"))
                            .isInstanceOf(io.saasforge.document.adapter.docx.PoiDocxTextTemplateVariableExtractor.class);
                });
    }


    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withBean(tools.jackson.databind.ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(DocumentContentAutoConfiguration.class, DocumentRuntimeAutoConfiguration.class, DocumentRenderingAutoConfiguration.class));

    @Test
    void registersDefaultDocxTextRuntime() {
        contextRunner.run(context -> {
            assertThat(context).getBean(DocxTextTemplateRenderPort.class)
                    .isInstanceOf(PoiDocxTextTemplateRenderAdapter.class);
            assertThat(context).getBean(DocumentTemplateRenderer.class)
                    .isInstanceOf(DocxTextDocumentTemplateRenderer.class);
            assertThat(context).hasSingleBean(DocumentFieldMappingService.class);
            assertThat(context).hasSingleBean(DocumentTemplateVariableExtractor.class);
            assertThat(context).doesNotHaveBean(DocumentRenderApplicationService.class);
            assertThat(context).doesNotHaveBean(DocumentTemplateVariableExtractionService.class);
        });
    }

    @Test
    void backsOffWhenCustomDocxTextTemplateRenderPortIsProvided() {
        DocxTextTemplateRenderPort customPort = (templateDocx, variables) -> templateDocx;

        contextRunner
                .withBean(DocxTextTemplateRenderPort.class, () -> customPort)
                .run(context -> assertThat(context).hasSingleBean(DocxTextTemplateRenderPort.class));
    }

    @Test
    void wiresRenderApplicationServiceWhenTemplateRuntimeDependenciesAreAvailable() {
        contextRunner
                .withBean(DocumentTemplateMappingResolver.class, () -> mock(DocumentTemplateMappingResolver.class))
                .withBean(DocumentTemplateSourcePort.class, () -> mock(DocumentTemplateSourcePort.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(DocumentRenderApplicationService.class);
                    assertThat(context).hasSingleBean(DocumentTemplateVariableExtractionService.class);
                });
    }

    @Test
    void assemblesDefaultSourceResolverAndRenderingAfterTheirExternalDependencies() {
        contextRunner
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.document.application.DocumentPublishedContentReader.class,
                        () -> mock(io.saasforge.document.application.DocumentPublishedContentReader.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DocumentTemplateSourcePort.class))
                            .isInstanceOf(io.saasforge.document.adapter.file.FileAssetDocumentTemplateSource.class);
                    assertThat(context.getBean(DocumentTemplateMappingResolver.class))
                            .isInstanceOf(io.saasforge.document.application.CompositeDocumentTemplateMappingResolver.class);
                    assertThat(context).hasSingleBean(DocumentRenderApplicationService.class);
                    assertThat(context).hasSingleBean(DocumentTemplateVariableExtractionService.class);
                });
    }

    @Test
    void sourceWithoutPublishedMappingsEnablesExtractionOnly() {
        contextRunner
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DocumentTemplateVariableExtractionService.class);
                    assertThat(context).doesNotHaveBean(DocumentTemplateMappingResolver.class);
                    assertThat(context).doesNotHaveBean(DocumentRenderApplicationService.class);
                });
    }

    @Test
    void preservesCustomRenderingServicesAndPorts() {
        var renderer = mock(DocumentRenderApplicationService.class);
        var extraction = mock(DocumentTemplateVariableExtractionService.class);
        var source = mock(DocumentTemplateSourcePort.class);
        var mapping = mock(DocumentTemplateMappingResolver.class);
        contextRunner
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.document.application.DocumentPublishedContentReader.class,
                        () -> mock(io.saasforge.document.application.DocumentPublishedContentReader.class))
                .withBean(DocumentTemplateSourcePort.class, () -> source)
                .withBean(DocumentTemplateMappingResolver.class, () -> mapping)
                .withBean(DocumentRenderApplicationService.class, () -> renderer)
                .withBean(DocumentTemplateVariableExtractionService.class, () -> extraction)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(DocumentTemplateSourcePort.class)).isSameAs(source);
                    assertThat(context.getBean(DocumentTemplateMappingResolver.class)).isSameAs(mapping);
                    assertThat(context.getBean(DocumentRenderApplicationService.class)).isSameAs(renderer);
                    assertThat(context.getBean(DocumentTemplateVariableExtractionService.class)).isSameAs(extraction);
                });
    }

    @Test
    void wiresManagementServiceAndMutationGuardWhenDependenciesAreAvailable() {
        contextRunner
                .withBean(DocumentTemplateRepository.class, () -> mock(DocumentTemplateRepository.class))
                .withBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class, () -> mock(io.saasforge.document.port.DocumentTemplateRevisionRepository.class))
                .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.document.application.DocumentTemplatePublicationService.class, () -> mock(io.saasforge.document.application.DocumentTemplatePublicationService.class))
                .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(DocumentTemplateManagementApplicationService.class);
                    assertThat(context).hasSingleBean(DocumentTemplateFileMutationGuard.class);
                    assertThat(context).hasSingleBean(DocumentTemplateSourcePort.class);
                });
    }

    @Test
    void registersPublishedSourceMutationGuardWithoutAuthorizationDependencies() {
        contextRunner
                .withBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class,
                        () -> mock(io.saasforge.document.port.DocumentTemplateRevisionRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DocumentTemplateFileMutationGuard.class);
                    assertThat(context).doesNotHaveBean(AuthorizationPort.class);
                });
    }

    @Test
    void ordersDocumentManagementAfterIamAuthorizationIsAvailable() {
        AutoConfiguration autoConfiguration = DocumentRuntimeAutoConfiguration.class
                .getAnnotation(AutoConfiguration.class);

        assertThat(Arrays.asList(autoConfiguration.afterName()))
                .contains("io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration");
    }

    @Test
    void missingManagementDependenciesDoesNotBreakDocumentRenderingRuntime() {
        contextRunner
                .withBean(DocumentTemplateRepository.class, () -> mock(DocumentTemplateRepository.class))
                .withBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class, () -> mock(io.saasforge.document.port.DocumentTemplateRevisionRepository.class))
                .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
                .withBean(DocumentTemplateMappingResolver.class, () -> mock(DocumentTemplateMappingResolver.class))
                .withBean(DocumentTemplateSourcePort.class, () -> mock(DocumentTemplateSourcePort.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(DocumentTemplateManagementApplicationService.class);
                    assertThat(context).hasSingleBean(DocumentTemplateFileMutationGuard.class);
                    assertThat(context).hasSingleBean(DocumentRenderApplicationService.class);
                });
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "default", "PLATFORM", "Default", 0),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "tester", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace"
        );
    }
}
