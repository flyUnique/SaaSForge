package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionRouteSelectorTest {

    private final ManagedFunctionRouteSelector selector = new ManagedFunctionRouteSelector();

    @Test
    void selectsDeterministicallyForSameInvocation() {
        List<ManagedFunctionTargetSnapshot> targets = List.of(
                target("a", 1),
                target("b", 1),
                target("c", 1)
        );

        ManagedFunctionRoutePlan first = selector.select("demo.echo", "inv-42", targets);
        ManagedFunctionRoutePlan second = selector.select("demo.echo", "inv-42", List.of(
                target("c", 1),
                target("b", 1),
                target("a", 1)
        ));

        assertThat(first.primary().code()).isEqualTo(second.primary().code());
        assertThat(first.candidates()).extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactlyElementsOf(second.candidates().stream().map(ManagedFunctionTargetSnapshot::code).toList());
    }

    private static ManagedFunctionTargetSnapshot target(String code, int weight) {
        return new ManagedFunctionTargetSnapshot(
                code,
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.LOCAL,
                InvocationMode.SYNC,
                weight,
                true,
                null,
                null,
                null,
                null,
                null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(5),
                "v1"
        );
    }
}
