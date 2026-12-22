package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import java.util.Objects;

/** Reauthorizes the persisted requester without inventing a login session for a worker. */
public final class FileParseExecutionBusinessContexts {
    private FileParseExecutionBusinessContexts() { }

    public static FileParseBusinessContext resolve(FileParseProcessorContext context, FileParseAiExecutionContextResolver resolver) {
        var request = context.requireWorkspace().request();
        var security = Objects.requireNonNull(resolver.resolve(context), "current requester context is unavailable");
        if (!context.sourceAppId().equals(security.appId()) || !context.tenantId().equals(security.tenantId())
                || security.actor() == null || request.requestedById() == null || request.requestedById() <= 0
                || !request.requestedById().equals(security.actor().actorId())
                || !Objects.equals(request.requestedByType(), security.actor().actorType().name())) {
            throw new IllegalArgumentException("execution requires the current trusted requester context");
        }
        return FileParseBusinessContext.forExecution(context.sourceAppId(), context.tenantId(), security.actor().actorId(),
                security.traceId(), "file-parse-request:" + context.requestId());
    }
}
