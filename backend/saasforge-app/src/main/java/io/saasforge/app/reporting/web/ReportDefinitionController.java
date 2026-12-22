package io.saasforge.app.reporting.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.definition.ReportDefinitionPage;
import io.saasforge.reporting.application.definition.ReportVersionPage;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/reports")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportDefinitionController extends ReportingControllerSupport {

    private final ObjectProvider<ReportDefinitionApplicationService> definitionService;
    private final ObjectProvider<ReportPreviewApplicationService> previewService;
    private final ObjectProvider<ReportCanonicalJson> canonicalJsonProvider;

    public ReportDefinitionController(
            ObjectProvider<ReportDefinitionApplicationService> definitionService,
            ObjectProvider<ReportPreviewApplicationService> previewService,
            ObjectProvider<ReportCanonicalJson> canonicalJson
    ) {
        this.definitionService = definitionService;
        this.previewService = previewService;
        this.canonicalJsonProvider = canonicalJson;
    }

    @GetMapping
    public WebResponse<PageResult<ReportingWebMapper.DefinitionView>> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportDefinitionPage result = required(definitionService).page(
                context,
                new ReportDefinitionApplicationService.PageReportsQuery(
                        keyword, enabled, offset(page), page.pageSize())
        );
        return WebResponse.success(pageResult(
                result.items(), result.total(), page, ReportingWebMapper::definition));
    }

    @PostMapping
    public WebResponse<ReportingWebMapper.DefinitionView> create(
            @RequestBody CreateReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.definition(
                required(definitionService).create(context, request.command(canonicalJson()))));
    }

    @GetMapping("/{reportId}")
    public WebResponse<ReportingWebMapper.DefinitionView> get(@PathVariable Long reportId) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.definition(
                required(definitionService).get(context, reportId)));
    }

    @GetMapping("/by-code/{reportCode}/published")
    public WebResponse<ReportingWebMapper.VersionDetailView> publishedByCode(@PathVariable String reportCode) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).currentPublishedByCode(context, reportCode), canonicalJson()));
    }

    @GetMapping("/by-code/{reportCode}/runtime-definition")
    public WebResponse<RuntimeDefinitionView> runtimeDefinition(@PathVariable String reportCode) {
        ReportDefinitionApplicationService.RuntimeDefinition result =
                required(definitionService).runtimeDefinition(context(), reportCode);
        return WebResponse.success(new RuntimeDefinitionView(
                ReportingWebMapper.versionDetail(result.version(), canonicalJson()), result.managed()));
    }

    public record RuntimeDefinitionView(ReportingWebMapper.VersionDetailView version, boolean managed) {
    }

    @GetMapping("/{reportId}/versions")
    public WebResponse<PageResult<ReportingWebMapper.VersionSummaryView>> versions(
            @PathVariable Long reportId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportVersionPage result = required(definitionService).versions(
                context,
                new ReportDefinitionApplicationService.VersionsQuery(
                        reportId, offset(page), page.pageSize())
        );
        return WebResponse.success(pageResult(
                result.items(), result.total(), page, ReportingWebMapper::versionSummary));
    }

    @GetMapping("/{reportId}/versions/{versionId}")
    public WebResponse<ReportingWebMapper.VersionDetailView> version(
            @PathVariable Long reportId,
            @PathVariable Long versionId
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).version(context, reportId, versionId), canonicalJson()));
    }

    @GetMapping("/{reportId}/draft")
    public WebResponse<ReportingWebMapper.VersionDetailView> draft(@PathVariable Long reportId) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).currentDraft(context, reportId), canonicalJson()));
    }

    @PutMapping("/{reportId}/draft")
    public WebResponse<ReportingWebMapper.VersionDetailView> saveDraft(
            @PathVariable Long reportId,
            @RequestBody SaveDraftRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).saveDraft(
                        context, request.command(reportId, canonicalJson())), canonicalJson()));
    }

    @PostMapping("/{reportId}/drafts")
    public WebResponse<ReportingWebMapper.VersionDetailView> createDraft(
            @PathVariable Long reportId,
            @RequestBody CreateDraftRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).createDraft(context, request.command(reportId)),
                canonicalJson()));
    }

    @PostMapping("/{reportId}/validate")
    public WebResponse<ReportingWebMapper.VersionDetailView> validate(
            @PathVariable Long reportId,
            @RequestBody ValidateReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionDetail(
                required(definitionService).validate(context, request.command(reportId)),
                canonicalJson()));
    }

    @PostMapping("/{reportId}/preview")
    public WebResponse<ReportingWebMapper.PreviewView> preview(
            @PathVariable Long reportId,
            @RequestBody PreviewReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.preview(required(previewService).preview(
                context, new ReportPreviewApplicationService.PreviewReportCommand(
                        reportId, request.reportVersionId(), request.requiredExpectedVersionNo(),
                        request.parameters(canonicalJson())))));
    }

    @PostMapping("/{reportId}/publish")
    public WebResponse<ReportingWebMapper.VersionSummaryView> publish(
            @PathVariable Long reportId,
            @RequestBody PublishReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.versionSummary(
                required(definitionService).publish(context, request.command(reportId))));
    }

    @PostMapping("/{reportId}/archive")
    public WebResponse<ReportingWebMapper.DefinitionView> archive(
            @PathVariable Long reportId,
            @RequestBody ArchiveReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.definition(
                required(definitionService).archive(context, request.command(reportId))));
    }

    @PostMapping("/{reportId}/enable")
    public WebResponse<ReportingWebMapper.DefinitionView> enable(
            @PathVariable Long reportId,
            @RequestBody EnableReportRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.definition(
                required(definitionService).enable(context, request.command(reportId))));
    }

    private ReportCanonicalJson canonicalJson() {
        return required(canonicalJsonProvider);
    }
}

record CreateReportRequest(
        String code,
        String name,
        String description,
        JsonNode definition
) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.CreateReportCommand command(ReportCanonicalJson canonicalJson) {
        return new ReportDefinitionApplicationService.CreateReportCommand(
                code, name, description, ReportingStrictRequest.definition(definition, canonicalJson));
    }
}

record SaveDraftRequest(
        Long draftVersionId,
        Long expectedVersionNo,
        JsonNode definition
) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.SaveDraftCommand command(
            Long reportId,
            ReportCanonicalJson canonicalJson
    ) {
        return new ReportDefinitionApplicationService.SaveDraftCommand(
                reportId,
                ReportingStrictRequest.requiredId(draftVersionId),
                ReportingStrictRequest.expectedVersion(expectedVersionNo),
                ReportingStrictRequest.definition(definition, canonicalJson)
        );
    }
}

record CreateDraftRequest(
        Long expectedDefinitionVersionNo,
        Long sourceVersionId
) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.CreateDraftCommand command(Long reportId) {
        return new ReportDefinitionApplicationService.CreateDraftCommand(
                reportId, sourceVersionId,
                ReportingStrictRequest.expectedVersion(expectedDefinitionVersionNo));
    }
}

record ValidateReportRequest(
        Long draftVersionId,
        Long expectedVersionNo
) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.ValidateReportCommand command(Long reportId) {
        return new ReportDefinitionApplicationService.ValidateReportCommand(
                reportId,
                ReportingStrictRequest.requiredId(draftVersionId),
                ReportingStrictRequest.expectedVersion(expectedVersionNo)
        );
    }
}

record PreviewReportRequest(
        Long reportVersionId,
        Long expectedVersionNo,
        Long expectedDraftVersionNo,
        Map<String, JsonNode> parameters
) implements ReportingStrictRequest {

    long requiredExpectedVersionNo() {
        if (expectedVersionNo != null && expectedDraftVersionNo != null
                && !expectedVersionNo.equals(expectedDraftVersionNo)) {
            throw ReportingStrictRequest.invalidRequest();
        }
        Long expected = expectedVersionNo == null ? expectedDraftVersionNo : expectedVersionNo;
        return ReportingStrictRequest.expectedVersion(expected);
    }

    Map<String, ReportScalar> parameters(ReportCanonicalJson canonicalJson) {
        return ReportingStrictRequest.parameters(parameters, canonicalJson);
    }
}

record PublishReportRequest(Long expectedDraftVersionNo) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.PublishReportCommand command(Long reportId) {
        return new ReportDefinitionApplicationService.PublishReportCommand(
                reportId, ReportingStrictRequest.expectedVersion(expectedDraftVersionNo));
    }
}

record ArchiveReportRequest(Long expectedDefinitionVersionNo) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.ArchiveReportCommand command(Long reportId) {
        return new ReportDefinitionApplicationService.ArchiveReportCommand(
                reportId, ReportingStrictRequest.expectedVersion(expectedDefinitionVersionNo));
    }
}

record EnableReportRequest(Long expectedDefinitionVersionNo) implements ReportingStrictRequest {

    ReportDefinitionApplicationService.EnableReportCommand command(Long reportId) {
        return new ReportDefinitionApplicationService.EnableReportCommand(
                reportId, ReportingStrictRequest.expectedVersion(expectedDefinitionVersionNo));
    }
}
