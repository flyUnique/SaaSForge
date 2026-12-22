package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.metadatarelease.config.MetadataReleaseProperties;
import io.saasforge.app.metadatarelease.config.MetadataReleaseEnvironmentResolver;
import io.saasforge.metadatarelease.port.ReleaseReceiverProtocol;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/metadata-releases/receiver")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.API_KEY)
public class MetadataReleaseReceiverController {

    private final ObjectProvider<ReleasePromotionService> promotions;
    private final MetadataReleaseWebMapper mapper;
    private final MetadataReleaseProperties properties;
    private final String environmentId;

    public MetadataReleaseReceiverController(
            ObjectProvider<ReleasePromotionService> promotions,
            MetadataReleaseWebMapper mapper,
            ObjectProvider<MetadataReleaseProperties> properties, Environment environment
    ) {
        this.promotions = promotions;
        this.mapper = mapper;
        this.properties = properties.getIfAvailable(MetadataReleaseProperties::new);
        this.environmentId = MetadataReleaseEnvironmentResolver.resolve(environment);
    }

    @GetMapping("/identity")
    @RequirePermission(
            permissionCode = ReleasePromotionService.RECEIVER_RECEIVE,
            resourceCode = "metadata-release:receiver",
            scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<MetadataReleaseWebMapper.TargetIdentityView>> identity() {
        return ResponseEntity.ok().header(ReleaseReceiverProtocol.VERSION_HEADER, ReleaseReceiverProtocol.VERSION)
                .body(WebResponse.success(mapper.targetIdentity(required().receiverIdentity(access()))));
    }

    @PostMapping("/v2/bundles")
    @RequirePermission(
            permissionCode = ReleasePromotionService.RECEIVER_RECEIVE,
            resourceCode = "metadata-release:receiver",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.ReceiverReceiptView> receive(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            HttpServletRequest request
    ) throws IOException {
        var access = access();
        requireDestination(request, environmentId, access);
        byte[] body = BoundedRequestBodyReader.read(request, properties.getMaxBundleBytes());
        return WebResponse.success(mapper.receiverReceipt(required().receive(
                access, mapper.bundle(body, properties.getMaxBundleBytes()), idempotencyKey)));
    }

    @GetMapping("/receipts/{idempotencyKey}")
    @RequirePermission(
            permissionCode = ReleasePromotionService.RECEIVER_READ,
            resourceCode = "metadata-release:receiver",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.ReceiptView> receipt(
            @PathVariable String idempotencyKey
    ) {
        return WebResponse.success(mapper.receipt(
                required().lookupReceipt(access(), idempotencyKey)));
    }

    @GetMapping("/v2/receipts/{idempotencyKey}")
    @RequirePermission(permissionCode = ReleasePromotionService.RECEIVER_READ,
            resourceCode = "metadata-release:receiver", scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.ReceiverReceiptView> guardedReceipt(
            @PathVariable String idempotencyKey, HttpServletRequest request) {
        var access = access();
        requireDestination(request, environmentId, access);
        return WebResponse.success(mapper.receiverReceipt(required().lookupReceipt(access, idempotencyKey)));
    }

    static void requireDestination(HttpServletRequest request, String environmentId, ReleaseAccess access) {
        ReleaseReceiverProtocol.requireDestination(request.getHeader(ReleaseReceiverProtocol.VERSION_HEADER),
                request.getHeader(ReleaseReceiverProtocol.ENVIRONMENT_HEADER), request.getHeader(ReleaseReceiverProtocol.APP_HEADER),
                environmentId, access.appCode());
    }

    private ReleasePromotionService required() {
        ReleasePromotionService service = promotions.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("METADATA_RELEASE_UNAVAILABLE");
        }
        return service;
    }

    private static ReleaseAccess access() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return new ReleaseAccess(
                context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(
                        context.actor().actorType(),
                        context.actor().actorId(),
                        null),
                context);
    }
}
