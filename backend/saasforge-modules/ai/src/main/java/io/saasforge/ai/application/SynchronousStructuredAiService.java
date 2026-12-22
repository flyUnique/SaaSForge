package io.saasforge.ai.application;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiUseCaseRepository;

import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.common.http.ProviderHttpCredentials;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

public final class SynchronousStructuredAiService {

    private final AiUseCaseRepository useCaseRepository;
    private final AiExecutionService executionService;

    public SynchronousStructuredAiService(
            AiUseCaseRepository useCaseRepository,
            AiExecutionService executionService
    ) {
        this.useCaseRepository = Objects.requireNonNull(useCaseRepository, "useCaseRepository must not be null");
        this.executionService = Objects.requireNonNull(executionService, "executionService must not be null");
    }

    @FunctionalInterface
    public interface OwnedDispatch {
        AiExecutionResult execute(AiResolvedModelProfile resolved, Duration timeout,
                Function<ProviderHttpCredentials.Attempt, AiExecutionResult> call);
    }

    public AiExecutionResult execute(ExecuteAiUseCaseCommand command) {
        return executeSynchronous(command, null);
    }

    public AiExecutionResult executeOwned(ExecuteAiUseCaseCommand command, OwnedDispatch dispatch) {
        return executeSynchronous(command, Objects.requireNonNull(dispatch));
    }

    private AiExecutionResult executeSynchronous(ExecuteAiUseCaseCommand command, OwnedDispatch dispatch) {
        Objects.requireNonNull(command, "command must not be null");
        AiUseCase useCase = useCaseRepository.findEffectiveEnabled(command.context().appId(), command.context().tenantId(), command.useCaseCode())
                .orElseThrow(() -> new IllegalArgumentException("AI use case is unavailable"));
        if (!useCase.enabled()) {
            throw new IllegalArgumentException("AI use case is unavailable");
        }
        if (useCase.executionMode() != AiExecutionMode.SYNC) {
            throw new AiSynchronousUseCaseRequiredException();
        }
        AiExecutionResult result = dispatch == null ? executionService.execute(command) : executionService.execute(command, dispatch);
        if (result == null || result.output() == null || result.asyncJobId() != null) {
            throw new IllegalStateException("AI synchronous execution did not return structured output");
        }
        return result;
    }
}
