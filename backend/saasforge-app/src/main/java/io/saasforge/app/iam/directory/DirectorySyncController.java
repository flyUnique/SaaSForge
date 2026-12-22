package io.saasforge.app.iam.directory;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.application.directory.DirectoryIdentityManagementService;
import io.saasforge.iam.application.directory.DirectoryIdentityQueryService;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/iam/identity-sync")
@RequirePrincipal(PrincipalType.SYS_USER)
public class DirectorySyncController {
    private final DirectorySyncApplicationService sync;
    private final DirectoryIdentityManagementService bindings;
    private final DirectoryIdentityQueryService query;
    private final DirectorySourceRegistry sources;
    public DirectorySyncController(DirectorySyncApplicationService sync, DirectoryIdentityManagementService bindings,
            DirectoryIdentityQueryService query, DirectorySourceRegistry sources) {
        this.sync = sync; this.bindings = bindings; this.query = query; this.sources = sources;
    }
    @GetMapping("/sources")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<List<SourceResponse>> sources(@RequestParam Map<String, String> parameters) {
        parameters(parameters, Set.of());
        return WebResponse.success(sync.listSources(SecurityContextHolder.requireContext()).stream()
                .map(s -> new SourceResponse(s.key().sourceCode(), s.displayName())).toList());
    }
    @PostMapping("/runs")
    @RequirePermission(permissionCode = "iam:identity-sync:run", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<RunResponse> start(@RequestBody JsonNode body, @RequestParam Map<String, String> parameters) {
        parameters(parameters, Set.of()); var request = JsonContractSupport.readContract(body, StartRequest.class);
        return WebResponse.success(RunResponse.from(sync.start(SecurityContextHolder.requireContext(), request.sourceCode(), request.requestId())));
    }
    @GetMapping("/runs")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<PageResult<RunResponse>> runs(@RequestParam Map<String, String> parameters) {
        var request = page(parameters, Set.of()); var result = sync.page(SecurityContextHolder.requireContext(), request.offset(), request.pageSize());
        return WebResponse.success(PageResult.of(result.items().stream().map(RunResponse::from).toList(), result.total(), request));
    }
    @GetMapping("/runs/{runId}")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<RunResponse> run(@PathVariable Long runId, @RequestParam Map<String, String> parameters) {
        parameters(parameters, Set.of()); return WebResponse.success(RunResponse.from(sync.get(SecurityContextHolder.requireContext(), runId)));
    }
    @GetMapping("/runs/{runId}/items")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<PageResult<io.saasforge.iam.core.directory.DirectorySyncItem>> items(@PathVariable Long runId,
            @RequestParam Map<String, String> parameters) {
        var request = page(parameters, Set.of()); var result = sync.items(SecurityContextHolder.requireContext(), runId, request.offset(), request.pageSize());
        return WebResponse.success(PageResult.of(result.items(), result.total(), request));
    }
    @GetMapping("/identities")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<PageResult<DirectoryIdentityQueryService.IdentityView>> identities(@RequestParam Map<String, String> parameters) {
        var request = page(parameters, Set.of("sourceCode", "keyword"));
        var result = query.identities(SecurityContextHolder.requireContext(), parameters.get("sourceCode"), parameters.get("keyword"), request.offset(), request.pageSize());
        return WebResponse.success(PageResult.of(result.items(), result.total(), request));
    }
    @GetMapping("/user-candidates")
    @RequirePermission(permissionCode = "iam:identity-sync:read", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<PageResult<DirectoryIdentityQueryService.UserCandidate>> candidates(@RequestParam Map<String, String> parameters) {
        var request = page(parameters, Set.of("keyword"));
        var result = query.users(SecurityContextHolder.requireContext(), parameters.get("keyword"), request.offset(), request.pageSize());
        return WebResponse.success(PageResult.of(result.items(), result.total(), request));
    }
    @PostMapping("/bindings")
    @RequirePermission(permissionCode = "iam:identity-sync:bind", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<Long> bind(@RequestBody JsonNode body, @RequestParam Map<String, String> parameters) {
        parameters(parameters, Set.of()); var request = JsonContractSupport.readContract(body, BindRequest.class);
        return WebResponse.success(bindings.bind(SecurityContextHolder.requireContext(), sources.source(request.sourceCode()).key(),
                request.externalUuid(), io.saasforge.common.id.InternalIdStrings.requirePositive(request.localUserId())).identityId());
    }
    @DeleteMapping("/bindings/{identityId}")
    @RequirePermission(permissionCode = "iam:identity-sync:unbind", resourceCode = "iam:identity-sync", scope = DataScopeType.ALL)
    public WebResponse<Void> unbind(@PathVariable Long identityId, @RequestParam Map<String, String> parameters) {
        parameters(parameters, Set.of()); bindings.unbind(SecurityContextHolder.requireContext(), identityId); return WebResponse.success(null);
    }
    private static void parameters(Map<String, String> values, Set<String> allowed) {
        if (!allowed.containsAll(values.keySet())) { throw new IllegalArgumentException("Unsupported directory query parameter"); }
    }
    private static PageRequest page(Map<String, String> values, Set<String> extra) {
        var allowed = new java.util.HashSet<>(extra); allowed.add("pageNo"); allowed.add("pageSize"); parameters(values, allowed);
        return PageRequest.of(values.get("pageNo") == null ? null : Integer.valueOf(values.get("pageNo")),
                values.get("pageSize") == null ? null : Integer.valueOf(values.get("pageSize")));
    }
    public record StartRequest(String sourceCode, String requestId) { }
    public record BindRequest(String sourceCode, String externalUuid, String localUserId) { }
    public record SourceResponse(String sourceCode, String displayName) { }
    public record RunResponse(Long runId, String sourceCode, Long jobId, String status, int attempt, boolean scanComplete,
            Long sourceTotal, long processedCount, long createdCount, long updatedCount, long unchangedCount,
            long departedCount, long conflictCount, long failedCount, String errorCode, Instant requestedAt, Instant completedAt) {
        static RunResponse from(DirectorySyncRun run) {
            var counts = run.counts();
            return new RunResponse(run.runId(), run.sourceKey().sourceCode(), run.jobId(), run.status().name(), run.attempt(), run.scanComplete(),
                    run.sourceTotal(), counts.processed(), counts.created(), counts.updated(), counts.unchanged(), counts.departed(), counts.conflict(), counts.failed(),
                    run.lastErrorCode(), run.requestedAt(), run.completedAt());
        }
    }
}
