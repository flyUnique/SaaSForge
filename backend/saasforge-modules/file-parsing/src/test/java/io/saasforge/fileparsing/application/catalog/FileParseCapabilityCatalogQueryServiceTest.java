package io.saasforge.fileparsing.application.catalog;

import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseCapabilityCatalogQueryServiceTest {

    @Test
    void catalogsRegisteredCapabilitiesInStableOrder() {
        FileParseCapabilityCatalogQueryService service = new FileParseCapabilityCatalogQueryService(
                new FileParseBusinessHandlerRegistry(List.of(
                        handler("zeta.handler"),
                        handler("alpha.handler")
                )),
                new FileParseProcessorRegistry(List.of(
                        processor("doc.extract", "2", FileParseStageCode.EXTRACT, true),
                        processor("builtin.input-validate", "1", FileParseStageCode.INPUT_VALIDATE, false)
                ), Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(
                        policy("z-policy"),
                        policy("a-policy")
                )),
                new FileParseInputAdapterRegistry(List.of(
                        adapter("image", Set.of("image/png", "image/jpeg")),
                        adapter("pdf", Set.of("application/pdf"))
                ))
        );

        FileParseCapabilityCatalogQueryService.FileParseCapabilityCatalog catalog = service.catalog();

        assertThat(catalog.businessHandlers())
                .extracting(FileParseCapabilityCatalogQueryService.BusinessHandlerOption::handlerCode)
                .containsExactly("alpha.handler", "zeta.handler");
        assertThat(catalog.processors())
                .extracting(FileParseCapabilityCatalogQueryService.ProcessorOption::processorCode)
                .containsExactly("builtin.input-validate", "doc.extract");
        assertThat(catalog.routePolicies())
                .extracting(FileParseCapabilityCatalogQueryService.RoutePolicyOption::policyCode)
                .containsExactly("a-policy", "z-policy");
        assertThat(catalog.contentTypes())
                .containsExactly("application/pdf", "image/jpeg", "image/png");
        assertThat(catalog.processors().getFirst().skippable()).isFalse();
        assertThat(catalog.processors().get(1).skippable()).isTrue();
    }

    @Test
    void catalogListsEachCurrentPolicyWithoutHidingCustomCodes() {
        FileParseCapabilityCatalogQueryService service = new FileParseCapabilityCatalogQueryService(
                new FileParseBusinessHandlerRegistry(List.of()),
                new FileParseProcessorRegistry(List.of(), Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(
                        policy("local-only-v1"),
                        policy("managed-function-only-v1"),
                        policy("managed-function-auto-v1"),
                        policy("sandbox-only-v1")
                )),
                new FileParseInputAdapterRegistry(List.of())
        );

        assertThat(service.catalog().routePolicies())
                .extracting(FileParseCapabilityCatalogQueryService.RoutePolicyOption::policyCode)
                .containsExactly(
                        "local-only-v1",
                        "managed-function-auto-v1",
                        "managed-function-only-v1",
                        "sandbox-only-v1"
                );
    }

    @Test
    void catalogReturnsProcessorDescriptorsWithSafeParameterSchemaAndArtifactContracts() {
        FileParseCapabilityCatalogQueryService service = new FileParseCapabilityCatalogQueryService(
                new FileParseBusinessHandlerRegistry(List.of()),
                new FileParseProcessorRegistry(List.of(
                        processor("builtin.document-preprocess", "2", FileParseStageCode.PREPROCESS, true)
                ), Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(policy("local-only-v1"))),
                new FileParseInputAdapterRegistry(List.of())
        );

        FileParseCapabilityCatalogQueryService.FileParseCapabilityCatalog catalog = service.catalog();

        assertThat(catalog.processors()).anySatisfy(processor -> {
            assertThat(processor.processorCode()).isEqualTo("builtin.document-preprocess");
            assertThat(processor.outputArtifactRoles()).contains("PREPROCESS_PAGE");
            assertThat(processor.safeParameterSchema()).isNotNull();
        });
    }

    private static FileParseBusinessHandler handler(String code) {
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn(code);
        return handler;
    }

    private static FileParseStageProcessor processor(
            String code,
            String version,
            FileParseStageCode stageCode,
            boolean skippable
    ) {
        return new FileParseStageProcessor() {
            @Override
            public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                return new io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor(
                        code,
                        version,
                        stageCode,
                        Set.of(FileParseExecutionTarget.IN_PROCESS),
                        Set.of(),
                        stageCode == FileParseStageCode.PREPROCESS
                                ? Set.of(FileParseArtifactRole.PREPROCESS_PAGE)
                                : Set.of(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                        Set.of(),
                        false,
                        false,
                        skippable, Set.of()
                );
            }

            @Override
            public String processorCode() {
                return code;
            }

            @Override
            public String processorVersion() {
                return version;
            }

            @Override
            public FileParseStageCode stageCode() {
                return stageCode;
            }

            @Override
            public Set<FileParseExecutionTarget> allowedTargets() {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public boolean skippable() {
                return skippable;
            }

            @Override
            public long maximumInputBytes() {
                return 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static FileParseExecutionPolicy policy(String code) {
        return new FileParseExecutionPolicy() {
            @Override
            public Set<FileParseExecutionTarget> targetsForDefinition(
                    io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition
            ) {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public String policyCode() {
                return code;
            }

            @Override
            public FileParseExecutionPlan resolve(FileParseProcessorContext context) {
                return new FileParseExecutionPlan(code, FileParseExecutionTarget.IN_PROCESS, Map.of());
            }
        };
    }

    private static FileParseInputAdapter adapter(String code, Set<String> contentTypes) {
        return new FileParseInputAdapter() {
            @Override
            public String adapterCode() {
                return code;
            }

            @Override
            public Set<String> supportedContentTypes() {
                return contentTypes;
            }

            @Override
            public FileParseInputInspection inspect(String contentType, byte[] header) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
