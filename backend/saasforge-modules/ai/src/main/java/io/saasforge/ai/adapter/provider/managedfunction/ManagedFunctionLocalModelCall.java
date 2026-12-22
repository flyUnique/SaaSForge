package io.saasforge.ai.adapter.provider.managedfunction;

import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

/** The admitted AI attempt together with the target selected by the function dispatcher. */
public final class ManagedFunctionLocalModelCall implements ProviderHttpCredentials.Attempt {
    record Origin(ManagedFunctionInvokeCommand command, ProviderHttpCredentials.Attempt attempt)
            implements LocalFunctionExecutor.Origin { }

    private final ProviderHttpCredentials.Attempt attempt;
    private final String functionCode;
    private final ManagedFunctionTargetSnapshot target;

    private ManagedFunctionLocalModelCall(ProviderHttpCredentials.Attempt attempt, String functionCode,
            ManagedFunctionTargetSnapshot target) {
        this.attempt = attempt;
        this.functionCode = functionCode;
        this.target = target;
    }

    static ManagedFunctionLocalModelCall claim(LocalFunctionExecutor.Invocation invocation, Origin origin) {
        var command = invocation.command();
        var target = invocation.target();
        var binding = invocation.binding();
        var attempt = origin.attempt();
        if (!origin.command().equals(command) || command.invocationMode() != InvocationMode.SYNC
                || target.invocationMode() != InvocationMode.SYNC || target.transport() != ManagedFunctionTransport.LOCAL
                || !target.enabled() || target.weight() <= 0
                || !Objects.equals(String.valueOf(attempt.sourceAppId()), command.appId())
                || !Objects.equals(String.valueOf(attempt.tenantId()), command.tenantId())
                || binding != null && (binding.routeReference().scope() != MetadataScope.APP
                    || !Objects.equals(binding.routeReference().appId(), attempt.sourceAppId()))) {
            throw AiChatCompletionLocalExecutor.unauthorized();
        }
        return new ManagedFunctionLocalModelCall(attempt, command.functionCode(), target);
    }

    public ProviderHttpCredentials.Attempt attempt() { return attempt; }
    public String functionCode() { return functionCode; }
    public ManagedFunctionTargetSnapshot target() { return target; }
    @Override public Long sourceAppId() { return attempt.sourceAppId(); }
    @Override public Long tenantId() { return attempt.tenantId(); }
    @Override public Instant deadline() { return attempt.deadline(); }
}
