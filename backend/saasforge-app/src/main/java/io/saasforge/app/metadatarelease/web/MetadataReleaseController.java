package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.app.metadatarelease.web.MetadataReleaseWebMapper.BindingCommand;
import io.saasforge.app.metadatarelease.web.MetadataReleaseWebMapper.InstallCommand;
import io.saasforge.app.metadatarelease.web.MetadataReleaseWebMapper.PushCommand;
import io.saasforge.app.metadatarelease.web.MetadataReleaseWebMapper.TargetCommand;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleaseActivationContextService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/metadata-releases")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MetadataReleaseController {

    private final ObjectProvider<ReleasePromotionService> promotions;
    private final ObjectProvider<ReleaseTargetCredentialAuthority> targetCredentials;
    private final ObjectProvider<ReleasePreflightService> preflights;
    private final ObjectProvider<ReleaseActivationContextService> activationContexts;
    private final ObjectProvider<EnvironmentBindingService> bindings;
    private final ObjectProvider<AsyncJobService> jobs;
    private final MetadataReleaseWebMapper mapper;

    public MetadataReleaseController(
            ObjectProvider<ReleasePromotionService> promotions,
            ObjectProvider<ReleasePreflightService> preflights,
            ObjectProvider<ReleaseActivationContextService> activationContexts,
            ObjectProvider<EnvironmentBindingService> bindings,
            ObjectProvider<AsyncJobService> jobs,
            ObjectProvider<ReleaseTargetCredentialAuthority> targetCredentials,
            MetadataReleaseWebMapper mapper
    ) {
        this.promotions = promotions;
        this.preflights = preflights;
        this.activationContexts = activationContexts;
        this.bindings = bindings;
        this.jobs = jobs;
        this.targetCredentials = targetCredentials;
        this.mapper = mapper;
    }

    @PostMapping("/bundles")
    @RequirePermission(
            permissionCode = ReleasePromotionService.BUNDLE_WRITE,
            resourceCode = "metadata-release:bundle",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.BundleView> createBundle(
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.bundle(required(promotions).createBundle(
                access(), mapper.createBundle(body).roots())));
    }

    @GetMapping("/bundles/{bundleId}")
    @RequirePermission(
            permissionCode = ReleasePromotionService.BUNDLE_READ,
            resourceCode = "metadata-release:bundle",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.BundleView> bundle(@PathVariable Long bundleId) {
        return WebResponse.success(mapper.bundle(
                bundleId, required(promotions).getBundle(access(), bundleId)));
    }

    @GetMapping("/bundles")
    @RequirePermission(
            permissionCode = ReleasePromotionService.BUNDLE_READ,
            resourceCode = "metadata-release:bundle",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.BundleHistoryView> bundles(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) Long beforeId
    ) {
        return WebResponse.success(mapper.bundleHistory(required(promotions)
                .bundleHistory(access(), limit, beforeId)));
    }

    @PostMapping("/bundles/{bundleId}/push")
    @RequirePermission(
            permissionCode = ReleasePromotionService.BUNDLE_PUSH,
            resourceCode = "metadata-release:bundle",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.ReceiptView> push(
            @PathVariable Long bundleId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode body
    ) {
        PushCommand command = mapper.push(body);
        return WebResponse.success(mapper.receipt(required(promotions).push(
                access(), bundleId, command.targetId(), idempotencyKey)));
    }

    @PostMapping("/targets")
    @RequirePermission(
            permissionCode = ReleasePromotionService.TARGET_WRITE,
            resourceCode = "metadata-release:target",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.TargetView> createTarget(
            @RequestBody JsonNode body
    ) {
        TargetCommand command = mapper.target(body);
        return WebResponse.success(mapper.target(required(promotions).createTarget(
                access(), command.targetCode(), command.targetEnvironmentId(), command.serviceBaseUri(),
                command.credentialId())));
    }

    @PutMapping("/targets/{targetId}/credential")
    @RequirePermission(
            permissionCode = ReleasePromotionService.TARGET_WRITE,
            resourceCode = "metadata-release:target",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.TargetView> replaceTargetCredential(
            @PathVariable Long targetId,
            @RequestBody JsonNode body
    ) {
        var command = mapper.targetCredential(body);
        return WebResponse.success(mapper.target(required(promotions).replaceTargetCredential(
                access(), targetId, command.expectedVersion(), command.credentialId())));
    }

    @GetMapping("/targets")
    @RequirePermission(
            permissionCode = ReleasePromotionService.TARGET_READ,
            resourceCode = "metadata-release:target",
            scope = DataScopeType.ALL)
    public WebResponse<PageResult<MetadataReleaseWebMapper.TargetView>> targets(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        ReleaseAccess access = access();
        ReleasePromotionService.TargetPage page = required(promotions).targetPage(access, request.pageNo(), request.pageSize());
        var authority = targetCredentials.getIfAvailable();
        var references = authority == null ? Map.<Long, ReleaseTargetCredentialAuthority.TargetCredentialReference>of()
                : authority.targetReferences(access.securityContext(), page.items().stream().map(TargetRecord::id).toList());
        return WebResponse.success(PageResult.of(page.items().stream()
                .map(target -> mapper.target(target, references.get(target.id()))).toList(), page.total(), request));
    }

    @PostMapping("/installations/{installationId}/preflight")
    @RequirePermission(
            permissionCode = ReleasePreflightService.INSTALL_PERMISSION,
            resourceCode = "metadata-release:installation",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.PreflightView> preflight(
            @PathVariable Long installationId
    ) {
        return WebResponse.success(mapper.preflight(
                required(preflights).preflight(access(), installationId)));
    }

    @GetMapping("/installations")
    @RequirePermission(
            permissionCode = ReleasePreflightService.READ_PERMISSION,
            resourceCode = "metadata-release:installation",
            scope = DataScopeType.ALL)
    public WebResponse<PageResult<MetadataReleaseWebMapper.InstallationView>> installations(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        ReleaseActivationContextService.InstallationPage page = required(activationContexts)
                .installationPage(access(), request.pageNo(), request.pageSize());
        return WebResponse.success(PageResult.of(page.items().stream()
                .map(item -> mapper.installation(item, page.summaries().get(item.id()))).toList(),
                page.total(), request));
    }

    @GetMapping("/installations/{installationId}")
    @RequirePermission(
            permissionCode = ReleasePreflightService.READ_PERMISSION,
            resourceCode = "metadata-release:installation",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.InstallationView> installation(
            @PathVariable Long installationId
    ) {
        var context = required(activationContexts).get(access(), installationId);
        return WebResponse.success(mapper.installation(context.installation(), context.publicationSummary()));
    }

    @GetMapping("/installations/{installationId}/activation-context")
    @RequirePermission(
            permissionCode = ReleasePreflightService.READ_PERMISSION,
            resourceCode = "metadata-release:installation",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.ActivationContextView> activationContext(
            @PathVariable Long installationId
    ) {
        return WebResponse.success(mapper.activationContext(
                required(activationContexts).get(access(), installationId)));
    }

    @GetMapping("/installations/{installationId}/binding-candidates")
    @RequirePermission(
            permissionCode = EnvironmentBindingService.READ_PERMISSION,
            resourceCode = "metadata-release:binding",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.BindingCandidatePageView> bindingCandidates(
            @PathVariable Long installationId,
            @RequestParam String logicalKey,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "") String search
    ) {
        return WebResponse.success(mapper.bindingCandidates(required(bindings).candidates(access(), installationId,
                logicalKey, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(offset, limit, search))));
    }

    @GetMapping("/installations/{installationId}/bindings")
    @RequirePermission(
            permissionCode = EnvironmentBindingService.READ_PERMISSION,
            resourceCode = "metadata-release:binding",
            scope = DataScopeType.ALL)
    public WebResponse<List<MetadataReleaseWebMapper.BindingView>> bindings(
            @PathVariable Long installationId
    ) {
        return WebResponse.success(required(bindings).bindings(access(), installationId).stream()
                .map(binding -> mapper.binding(installationId, binding))
                .toList());
    }

    @PostMapping("/installations/{installationId}/install")
    @RequirePermission(
            permissionCode = ReleasePreflightService.INSTALL_PERMISSION,
            resourceCode = "metadata-release:installation",
            scope = DataScopeType.ALL)
    public WebResponse<InstallJobView> install(
            @PathVariable Long installationId,
            @RequestBody JsonNode body
    ) {
        InstallCommand command = mapper.install(body);
        SecurityContext context = SecurityContextHolder.requireContext();
        AsyncJob job = required(jobs).submitOrGet(new SubmitAsyncJobCommand(
                        context.tenantId(), context.appId(),
                        MetadataReleaseInstallJobHandler.JOB_TYPE,
                        MetadataReleaseInstallJobHandler.BIZ_TYPE,
                        installationId.toString(),
                        Map.of("planRevision", Long.toString(command.planRevision()), "requesterSessionId", context.sessionId().toString()),
                        3,
                        command.idempotencyKey(),
                        AsyncJobTriggerMode.SCHEDULED,
                        0,
                        Duration.ofMinutes(10),
                        null,
                        true,
                        ExecutionScope.APP),
                new AsyncJobRequester(
                        context.actor().actorType(),
                        context.actor().actorId()));
        return WebResponse.success(new InstallJobView(
                job.jobId().toString(), installationId.toString(), job.status().name()));
    }

    @PostMapping("/installations/{installationId}/bindings")
    @RequirePermission(
            permissionCode = EnvironmentBindingService.BIND_PERMISSION,
            resourceCode = "metadata-release:binding",
            scope = DataScopeType.ALL)
    public WebResponse<MetadataReleaseWebMapper.BindingView> bind(
            @PathVariable Long installationId,
            @RequestBody JsonNode body
    ) {
        BindingCommand command = mapper.binding(body);
        return WebResponse.success(mapper.binding(required(bindings).bind(
                access(), installationId, command.logicalKey(),
                command.value(),
                command.expectedRevision())));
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

    private static <T> T required(ObjectProvider<T> provider) {
        T value = provider.getIfAvailable();
        if (value == null) {
            throw new IllegalStateException("METADATA_RELEASE_UNAVAILABLE");
        }
        return value;
    }

    public record InstallJobView(String jobId, String installationId, String status) {
    }
}
