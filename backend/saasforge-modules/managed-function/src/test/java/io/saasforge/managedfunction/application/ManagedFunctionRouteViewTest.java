package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionRouteViewTest {

    @Test
    void defensivelyCopiesTargets() {
        List<ManagedFunctionTargetSnapshot> targets = new ArrayList<>();
        targets.add(target("primary"));

        ManagedFunctionRouteView view = new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                "v1",
                Instant.EPOCH,
                0L,
                targets);
        targets.add(target("secondary"));

        assertThat(view.targets()).extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("primary");
        assertThatThrownBy(() -> view.targets().add(target("tertiary")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static ManagedFunctionTargetSnapshot target(String code) {
        return new ManagedFunctionTargetSnapshot(
                code,
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.LOCAL,
                InvocationMode.SYNC,
                1,
                true,
                null,
                null,
                null,
                null,
                null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30),
                "v1"
        );
    }
}
