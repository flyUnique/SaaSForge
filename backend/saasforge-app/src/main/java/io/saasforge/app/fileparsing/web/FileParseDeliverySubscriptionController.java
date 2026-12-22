package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionService;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.app.web.response.WebResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static io.saasforge.fileparsing.application.delivery.FileParseDeliveryManagementAccess.READ;
import static io.saasforge.fileparsing.application.delivery.FileParseDeliveryManagementAccess.RESOURCE;
import static io.saasforge.fileparsing.application.delivery.FileParseDeliveryManagementAccess.WRITE;

@RestController
@RequestMapping("/api/v1/file-parsing/delivery-subscriptions")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseDeliverySubscriptionController {
    private static final Set<String> CONFIGURATION_FIELDS = Set.of("endpoint", "eventKinds", "active", "credentialId");
    private final FileParseDeliverySubscriptionService service;

    public FileParseDeliverySubscriptionController(FileParseDeliverySubscriptionService service) {
        this.service = service;
    }

    @GetMapping
    @RequirePermission(permissionCode = READ, resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<View>> page(@RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize) {
        var request = PageRequest.of(pageNo, pageSize);
        var page = service.page(SecurityContextHolder.requireContext(), request.offset(), request.pageSize());
        return WebResponse.success(PageResult.of(page.items().stream().map(View::from).toList(), page.total(), request));
    }

    @PostMapping
    @RequirePermission(permissionCode = WRITE, resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> create(@RequestBody JsonNode body) {
        requireFields(body, "code");
        return WebResponse.success(View.from(service.create(SecurityContextHolder.requireContext(), text(body.path("code")),
                definition(body), credentialId(body))));
    }

    @PutMapping("/{subscriptionId}")
    @RequirePermission(permissionCode = WRITE, resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> update(@PathVariable String subscriptionId, @RequestBody JsonNode body) {
        requireFields(body, "versionNo");
        return WebResponse.success(View.from(service.update(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(subscriptionId, "subscriptionId"),
                LongValueContract.nonNegativeString(text(body.path("versionNo")), "versionNo"),
                definition(body), credentialId(body))));
    }

    private static void requireFields(JsonNode body, String actionField) {
        var allowed = new HashSet<>(CONFIGURATION_FIELDS);
        allowed.add(actionField);
        if (!body.isObject() || !allowed.containsAll(body.propertyNames())) throw invalid();
    }

    private static FileParseDeliverySubscription.Definition definition(JsonNode body) {
        try {
            var kinds = EnumSet.noneOf(FileParseCompletionFact.Kind.class);
            var raw = body.path("eventKinds");
            if (!raw.isArray() || raw.size() > FileParseCompletionFact.Kind.values().length) throw invalid();
            for (var kind : raw) {
                if (!kinds.add(FileParseCompletionFact.Kind.valueOf(text(kind)))) throw invalid();
            }
            var active = body.path("active");
            if (!active.isBoolean()) throw invalid();
            var endpoint = URI.create(text(body.path("endpoint")));
            return new FileParseDeliverySubscription.Definition(endpoint, kinds,
                    active.booleanValue(), "http".equalsIgnoreCase(endpoint.getScheme()));
        } catch (RuntimeException invalid) {
            throw invalid();
        }
    }

    private static String text(JsonNode value) {
        if (!value.isTextual()) throw invalid();
        return value.textValue();
    }

    private static Long credentialId(JsonNode body) {
        var value = body.get("credentialId");
        return value == null || value.isNull() ? null : LongValueContract.positiveString(text(value), "credentialId");
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("FILE_PARSE_DELIVERY_CONFIGURATION_INVALID");
    }

    public record View(String id, String code, String endpoint, Set<FileParseCompletionFact.Kind> eventKinds,
            boolean active, boolean allowLoopbackHttp, String versionNo, boolean bound, String credentialId) {
        private static View from(FileParseDeliverySubscriptionService.Configuration configuration) {
            var subscription = configuration.subscription();
            var definition = subscription.definition();
            var credentialId = configuration.credentialId();
            return new View(subscription.id().toString(), subscription.code(), definition.endpoint().toASCIIString(),
                    definition.kinds(), definition.active(), definition.allowLoopbackHttp(), Long.toString(subscription.versionNo()),
                    subscription.bindingId() != null, credentialId == null ? null : credentialId.toString());
        }
    }
}
