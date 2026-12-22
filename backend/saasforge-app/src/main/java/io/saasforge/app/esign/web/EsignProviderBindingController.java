package io.saasforge.app.esign.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.esign.application.EsignProviderBindingCatalog;
import io.saasforge.esign.application.EsignProviderReadiness;
import io.saasforge.esign.application.command.EsignProviderReadinessCommand;
import io.saasforge.esign.application.command.UpsertEsignSealBindingCommand;
import io.saasforge.esign.application.command.UpsertEsignSubjectBindingCommand;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/esign/provider-bindings")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class EsignProviderBindingController {

    private static final String RESOURCE_CODE = "esign:provider-binding";
    private static final String READ_PERMISSION = "esign:provider-binding:read";
    private static final String MANAGE_PERMISSION = "esign:provider-binding:manage";
    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "appId", "app_id", "tenantId", "tenant_id", "sourceAppId", "source_app_id",
            "appSecret", "secret", "callbackSecret", "signUrl", "callbackPayload"
    );

    private final ObjectProvider<EsignProviderBindingApplicationService> bindingServiceProvider;
    private final ObjectMapper objectMapper;

    public EsignProviderBindingController(
            ObjectProvider<EsignProviderBindingApplicationService> bindingServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.bindingServiceProvider = bindingServiceProvider;
        this.objectMapper = objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    @GetMapping("/subjects")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<EsignProviderBindingResponse.Subject>> listSubjects(
            @RequestParam EsignProvider provider,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        EsignProviderBindingCatalog catalog = bindingService().listBindings(context(), provider);
        List<EsignProviderBindingResponse.Subject> values = catalog.subjectBindings().stream()
                .map(EsignProviderBindingResponse.Subject::from)
                .toList();
        return WebResponse.success(page(values, request));
    }

    @PutMapping("/subjects")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignProviderBindingResponse.Subject> upsertSubject(@RequestBody JsonNode requestNode) {
        UpsertEsignSubjectBindingRequest request = read(requestNode, UpsertEsignSubjectBindingRequest.class);
        Long id = optionalId(request.id(), "id");
        Long version = optionalVersion(request.versionNo());
        requireUpdatePair(id, version);
        return WebResponse.success(EsignProviderBindingResponse.Subject.from(
                bindingService().upsertSubjectBinding(context(), new UpsertEsignSubjectBindingCommand(
                        id, version, request.provider(), request.subjectType(), request.subjectId(),
                        request.providerAccountId(), request.providerOrganizationId(), request.status()
                ))
        ));
    }

    @GetMapping("/seals")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<EsignProviderBindingResponse.Seal>> listSeals(
            @RequestParam EsignProvider provider,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        EsignProviderBindingCatalog catalog = bindingService().listBindings(context(), provider);
        List<EsignProviderBindingResponse.Seal> values = catalog.sealBindings().stream()
                .map(EsignProviderBindingResponse.Seal::from)
                .toList();
        return WebResponse.success(page(values, request));
    }

    @PutMapping("/seals")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignProviderBindingResponse.Seal> upsertSeal(@RequestBody JsonNode requestNode) {
        UpsertEsignSealBindingRequest request = read(requestNode, UpsertEsignSealBindingRequest.class);
        Long id = optionalId(request.id(), "id");
        Long version = optionalVersion(request.versionNo());
        requireUpdatePair(id, version);
        return WebResponse.success(EsignProviderBindingResponse.Seal.from(
                bindingService().upsertSealBinding(context(), new UpsertEsignSealBindingCommand(
                        id, version, request.provider(), requiredId(request.sealProfileId(), "sealProfileId"),
                        request.providerSealId(), request.status()
                ))
        ));
    }

    @PostMapping("/readiness")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignProviderReadiness> readiness(@RequestBody JsonNode requestNode) {
        EsignProviderReadinessRequest request = read(requestNode, EsignProviderReadinessRequest.class);
        return WebResponse.success(bindingService().checkReadiness(context(), new EsignProviderReadinessCommand(
                request.provider(), request.accountSubjectRef(), request.organizationSubjectRef(),
                request.sealSubjectRef()
        )));
    }

    private <T> T read(JsonNode node, Class<T> type) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("provider binding request must be a JSON object");
        }
        rejectForbidden(node);
        try {
            return objectMapper.treeToValue(node, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid provider binding request", ex);
        }
    }

    private EsignProviderBindingApplicationService bindingService() {
        return FeatureAvailability.require(
                bindingServiceProvider,
                "ESIGN_PROVIDER_BINDING_FEATURE_UNAVAILABLE",
                "e-sign provider binding feature is not configured"
        );
    }

    private static void rejectForbidden(JsonNode node) {
        if (node.isObject()) {
            node.properties().iterator().forEachRemaining(entry -> {
                if (FORBIDDEN_FIELDS.contains(entry.getKey())) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " is not allowed");
                }
                if (requiresStringValue(entry.getKey())
                        && !entry.getValue().isNull()
                        && !entry.getValue().isTextual()) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " must be a JSON string");
                }
                rejectForbidden(entry.getValue());
            });
        } else if (node.isArray()) {
            node.iterator().forEachRemaining(EsignProviderBindingController::rejectForbidden);
        }
    }

    private static boolean requiresStringValue(String field) {
        return field.equals("id") || field.equals("versionNo") || field.equals("subjectId")
                || field.equals("sealProfileId") || field.startsWith("provider") && field.endsWith("Id");
    }

    private static <T> PageResult<T> page(List<T> values, PageRequest request) {
        int from = Math.min(Math.toIntExact(request.offset()), values.size());
        int to = Math.min(from + request.pageSize(), values.size());
        return PageResult.of(values.subList(from, to), values.size(), request);
    }

    private static Long optionalId(String value, String field) {
        return value == null ? null : requiredId(value, field);
    }

    private static Long requiredId(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must be a positive string ID");
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw new IllegalArgumentException(field + " must be a positive string ID");
            }
            return id;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(field + " must be a positive string ID", ex);
        }
    }

    private static Long optionalVersion(String value) {
        if (value == null) {
            return null;
        }
        try {
            long version = Long.parseLong(value);
            if (version < 0) {
                throw new IllegalArgumentException("versionNo must be a non-negative string");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("versionNo must be a non-negative string", ex);
        }
    }

    private static void requireUpdatePair(Long id, Long version) {
        if ((id == null) != (version == null)) {
            throw new IllegalArgumentException("id and versionNo must be provided together");
        }
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }
}
