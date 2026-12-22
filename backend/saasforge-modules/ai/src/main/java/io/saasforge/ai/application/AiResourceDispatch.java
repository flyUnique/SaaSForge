package io.saasforge.ai.application;

import io.saasforge.ai.port.AiResolvedModelProfile;
import java.time.Duration;
import java.util.function.Supplier;
import java.util.function.Function;
import io.saasforge.common.http.ProviderHttpCredentials;

/** Resource admission is independent of durable dispatch authorization and precedes attempt allocation. */
@FunctionalInterface
public interface AiResourceDispatch {
    GovernedModelTurnResult execute(AiResolvedModelProfile resolved, Duration timeout, Supplier<GovernedModelTurnResult> call);

    default GovernedModelTurnResult executeOwned(AiResolvedModelProfile resolved, Duration timeout,
            Function<ProviderHttpCredentials.Attempt, GovernedModelTurnResult> call) {
        return execute(resolved, timeout, () -> call.apply(null));
    }

    @FunctionalInterface
    interface Owned extends AiResourceDispatch {
        @Override
        GovernedModelTurnResult executeOwned(AiResolvedModelProfile resolved, Duration timeout,
                Function<ProviderHttpCredentials.Attempt, GovernedModelTurnResult> call);

        @Override
        default GovernedModelTurnResult execute(AiResolvedModelProfile resolved, Duration timeout,
                Supplier<GovernedModelTurnResult> call) {
            return executeOwned(resolved, timeout, ignored -> call.get());
        }
    }
}
