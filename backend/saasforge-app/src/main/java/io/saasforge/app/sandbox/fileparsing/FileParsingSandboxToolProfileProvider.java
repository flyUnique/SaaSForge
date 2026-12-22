package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfig;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.List;
import java.util.Objects;

/** Explicit server-owned Tool-v1 software declarations. Ordinary Sandbox Stage configurations are not inferred. */
@FunctionalInterface
public interface FileParsingSandboxToolProfileProvider {
    List<Definition> definitions(Long appId);
    record Definition(String code, String version, String actorType, SandboxProcessExecutionConfig config,
            ExpressionImplementationManifest implementation) {
        public Definition {
            code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version);
            actorType = FileParseFlowContracts.text(actorType, "system actor type");
            if (!actorType.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("FLOW_SANDBOX_TOOL_PROFILE_INVALID"); Objects.requireNonNull(config); Objects.requireNonNull(implementation);
            if (config.resourceScopes() == null || config.outputPaths().size() != 1 || !"application/json".equals(config.requestContentType()))
                throw new IllegalArgumentException("FLOW_SANDBOX_TOOL_PROFILE_INVALID");
        }
    }
}
