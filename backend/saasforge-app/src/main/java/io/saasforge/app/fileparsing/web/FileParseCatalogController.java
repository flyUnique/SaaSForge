package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.BusinessHandlerOption;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.FileParseCapabilityCatalog;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.ProcessorOption;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.RoutePolicyOption;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import tools.jackson.databind.JsonNode;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/file-parsing/catalog")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseCatalogController {

    private static final String RESOURCE_CODE = "file-parsing:profile";

    private final ObjectProvider<FileParseCapabilityCatalogQueryService> serviceProvider;
    private final ObjectProvider<io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry> toolRegistries;
    private final ObjectProvider<io.saasforge.expression.port.ExpressionEngineProvider> expressionProviders;
    private final ObjectProvider<FileParseFlowStageSchemas> stageSchemas;

    public FileParseCatalogController(ObjectProvider<FileParseCapabilityCatalogQueryService> serviceProvider,
            ObjectProvider<io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry> toolRegistries,
            ObjectProvider<io.saasforge.expression.port.ExpressionEngineProvider> expressionProviders,
            ObjectProvider<FileParseFlowStageSchemas> stageSchemas) {
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider must not be null");
        this.toolRegistries = Objects.requireNonNull(toolRegistries);
        this.expressionProviders = Objects.requireNonNull(expressionProviders);
        this.stageSchemas = Objects.requireNonNull(stageSchemas);
    }

    @GetMapping("/tools")
    @RequirePermission(permissionCode = "file-parsing:profile:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<io.saasforge.app.web.page.PageResult<FileParseCapabilityCatalogQueryService.ToolOption>> tools(
            @org.springframework.web.bind.annotation.RequestParam(required = false) FileParseStageCode stageCode,
            @org.springframework.web.bind.annotation.RequestParam(required = false) io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant capability,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Integer pageNo,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Integer pageSize) {
        return FileParseToolFlowHttpSupport.page(service().tools(toolRegistries.getObject(), stageCode, capability,
                io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery.of(pageNo, pageSize)));
    }

    @GetMapping("/flow-stage-schemas")
    @RequirePermission(permissionCode = "file-parsing:profile:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<FileParseFlowStageSchema>> flowStageSchemas() {
        return WebResponse.success(stageSchemas.getObject().all().stream()
                .sorted(java.util.Comparator.comparing(FileParseFlowStageSchema::stage)).toList());
    }

    @GetMapping("/expressions")
    @RequirePermission(permissionCode = "file-parsing:profile:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<io.saasforge.expression.model.ExpressionProviderDescriptor>> expressions() {
        return WebResponse.success(expressionProviders.orderedStream().map(io.saasforge.expression.port.ExpressionEngineProvider::descriptor)
                .filter(value -> value.authoringProfile().isPresent())
                .sorted(java.util.Comparator.comparing((io.saasforge.expression.model.ExpressionProviderDescriptor value) -> value.coordinates().providerCode())
                        .thenComparing(value -> value.coordinates().providerContractVersion()).thenComparing(value -> value.coordinates().dialectVersion())).toList());
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "file-parsing:profile:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCapabilityCatalogResponse> catalog() {
        return WebResponse.success(FileParseCapabilityCatalogResponse.from(service().catalog()));
    }

    private FileParseCapabilityCatalogQueryService service() {
        return Objects.requireNonNull(
                serviceProvider.getIfAvailable(),
                "FileParseCapabilityCatalogQueryService is not available"
        );
    }

    public record FileParseCapabilityCatalogResponse(
            List<BusinessHandlerOptionResponse> businessHandlers,
            List<ProcessorOptionResponse> processors,
            List<RoutePolicyOptionResponse> routePolicies,
            List<String> contentTypes
    ) {
        static FileParseCapabilityCatalogResponse from(FileParseCapabilityCatalog catalog) {
            return new FileParseCapabilityCatalogResponse(
                    catalog.businessHandlers().stream().map(BusinessHandlerOptionResponse::from).toList(),
                    catalog.processors().stream().map(ProcessorOptionResponse::from).toList(),
                    catalog.routePolicies().stream().map(RoutePolicyOptionResponse::from).toList(),
                    catalog.contentTypes()
            );
        }
    }

    public record BusinessHandlerOptionResponse(String handlerCode) {
        static BusinessHandlerOptionResponse from(BusinessHandlerOption option) {
            return new BusinessHandlerOptionResponse(option.handlerCode());
        }
    }

    public record ProcessorOptionResponse(
            String processorCode,
            String processorVersion,
            FileParseStageCode stageCode,
            Set<FileParseExecutionTarget> allowedTargets,
            boolean skippable,
            Set<String> inputArtifactRoles,
            Set<String> outputArtifactRoles,
            JsonNode safeParameterSchema,
            Set<String> mayCreateCheckpointTypes,
            boolean mayCreateGroups,
            boolean mayCreateCandidateItems
    ) {
        static ProcessorOptionResponse from(ProcessorOption option) {
            return new ProcessorOptionResponse(
                    option.processorCode(),
                    option.processorVersion(),
                    option.stageCode(),
                    option.allowedTargets(),
                    option.skippable(),
                    option.inputArtifactRoles(),
                    option.outputArtifactRoles(),
                    option.safeParameterSchema(),
                    option.mayCreateCheckpointTypes(),
                    option.mayCreateGroups(),
                    option.mayCreateCandidateItems()
            );
        }
    }

    public record RoutePolicyOptionResponse(String policyCode) {
        static RoutePolicyOptionResponse from(RoutePolicyOption option) {
            return new RoutePolicyOptionResponse(option.policyCode());
        }
    }
}
