package io.saasforge.app.metadatapublication.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.State;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/** Native resource authorization is applied by the registered publication provider on every request. */
@RestController
@RequestMapping("/api/v1/metadata-changes/{resourceType}/{resourceKey}/versions/{revisionId}/publication")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MetadataPublicationController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<MetadataPublicationService> services;

    public MetadataPublicationController(ObjectProvider<MetadataPublicationService> services) {
        this.services = services;
    }

    @GetMapping
    public WebResponse<State> state(@PathVariable String resourceType, @PathVariable String resourceKey,
                                    @PathVariable Long revisionId, @RequestParam("metadataScope") MetadataScope scope) {
        return WebResponse.success(service().state(SecurityContextHolder.requireContext(),
                identity(scope, resourceType, resourceKey), revisionId));
    }

    @PostMapping
    public WebResponse<State> execute(@PathVariable String resourceType, @PathVariable String resourceKey,
                                      @PathVariable Long revisionId, @RequestParam("metadataScope") MetadataScope scope,
                                      @RequestBody JsonNode body) {
        if (!body.isObject() || body.size() != 3) throw invalid();
        body.propertyNames().iterator().forEachRemaining(field -> {
            if (!Set.of("action", "expectedContentRevision", "reason").contains(field)) throw invalid();
        });
        Action action;
        try { action = Action.valueOf(text(body, "action")); }
        catch (IllegalArgumentException exception) { throw invalid(); }
        return WebResponse.success(service().execute(SecurityContextHolder.requireContext(),
                identity(scope, resourceType, resourceKey), revisionId, action,
                text(body, "expectedContentRevision"), text(body, "reason")));
    }

    private MetadataIdentity identity(MetadataScope scope, String type, String key) {
        var context = SecurityContextHolder.requireContext();
        return switch (scope) {
            case APP -> new MetadataIdentity(scope, context.appId(), type, key);
            case TENANT -> new MetadataIdentity(scope, context.appId(), context.tenantId(), type, key);
            case GLOBAL -> new MetadataIdentity(scope, null, type, key);
        };
    }

    private MetadataPublicationService service() {
        return FeatureAvailability.require(services, "METADATA_PUBLICATION_UNAVAILABLE", "元数据发布能力未配置");
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ErrorType.BAD_REQUEST, "METADATA_PUBLICATION_REQUEST_INVALID", "发布请求字段不合法");
    }
}
