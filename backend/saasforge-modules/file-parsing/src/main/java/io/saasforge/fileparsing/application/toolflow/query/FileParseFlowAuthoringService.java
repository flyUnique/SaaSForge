package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.security.FileParseHttpUserContexts;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.security.SecurityContext;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Compiles unsaved logical Flow content against the actual App-scoped draft. No request, Job or execution owner is created. */
public final class FileParseFlowAuthoringService {
    public record AuthoringPreview(Long profileVersionId, long rowVersionNo, FileParseFlowPublicationAdmission.CompiledPreview preview) { }
    private final FileParseProfileManagementApplicationService profiles;
    private final Supplier<FileParseFlowPublicationAdmission> admission;

    public FileParseFlowAuthoringService(FileParseProfileManagementApplicationService profiles,
            Supplier<FileParseFlowPublicationAdmission> admission) {
        this.profiles = Objects.requireNonNull(profiles);
        this.admission = Objects.requireNonNull(admission);
    }

    public AuthoringPreview preview(SecurityContext context, String profileCode, FileParseStageCode stage, FileParseFlowDefinition flow) {
        FileParseHttpUserContexts.requireSession(context, "FILE_PARSE_FLOW_FORBIDDEN");
        var compiler = admission.get();
        if (compiler == null) {
            throw failure(ErrorType.CONFLICT, "FILE_PARSE_FLOW_PREVIEW_UNAVAILABLE");
        }
        var detail = profiles.get(context, profileCode);
        if (!profileCode.equals(detail.profileCode())) {
            throw failure(ErrorType.NOT_FOUND, "FILE_PARSE_PROFILE_NOT_FOUND");
        }
        var draft = detail.draftVersion().orElseThrow(() -> failure(ErrorType.CONFLICT, "FILE_PARSE_PROFILE_DRAFT_REQUIRED"));
        if (!profileCode.equals(draft.profileCode()) || !detail.profileId().equals(draft.profileId())
                || draft.status() != FileParseProfileVersion.Status.DRAFT) {
            throw failure(ErrorType.CONFLICT, "FILE_PARSE_PROFILE_DRAFT_REQUIRED");
        }
        try {
            return new AuthoringPreview(draft.profileVersionId(), draft.rowVersionNo(), compiler.preview(ExpressionScopeKey.app(context.appId()),
                    detail.profileCode(), draft.versionNo(), Objects.requireNonNull(stage), Objects.requireNonNull(flow)));
        } catch (FileParseFlowCompiler.CompileException invalid) {
            throw new ApplicationException(ErrorType.BAD_REQUEST, "FILE_PARSE_FLOW_INVALID", "FILE_PARSE_FLOW_INVALID",
                    Map.of("diagnostics", invalid.diagnostics()));
        }
    }

    private static ApplicationException failure(ErrorType type, String code) {
        return new ApplicationException(type, code, code);
    }
}
