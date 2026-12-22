package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionSessionControllerRegistryTest {

    private static final ManagedFunctionTargetSnapshot ALIYUN_TARGET = target(ManagedFunctionPlatform.ALIYUN_FC);
    private static final ManagedFunctionTargetSnapshot TENCENT_TARGET = target(ManagedFunctionPlatform.TENCENT_SCF);

    @Test
    void selectsExactlyOneControllerForThePublishedPlatform() {
        StubController aliyun = new StubController(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionSessionControllerRegistry registry = new ManagedFunctionSessionControllerRegistry(List.of(aliyun));

        assertThat(registry.require(ALIYUN_TARGET)).isSameAs(aliyun);
        assertThatThrownBy(() -> registry.require(TENCENT_TARGET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TENCENT_SCF");
    }

    @Test
    void rejectsDuplicateOrUnsupportedPlatformControllers() {
        assertThatThrownBy(() -> new ManagedFunctionSessionControllerRegistry(List.of(
                new StubController(ManagedFunctionPlatform.ALIYUN_FC),
                new StubController(ManagedFunctionPlatform.ALIYUN_FC))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ALIYUN_FC");

        assertThatThrownBy(() -> new ManagedFunctionSessionControllerRegistry(List.of(
                new StubController(ManagedFunctionPlatform.GENERIC))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GENERIC");
    }

    private static ManagedFunctionTargetSnapshot target(ManagedFunctionPlatform platform) {
        return new ManagedFunctionTargetSnapshot(
                "target", platform, ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.SYNC,
                100, true, "primary", "cn-hongkong", "sandbox", "LATEST",
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-Session-Id"), Duration.ofSeconds(30), "v1");
    }

    private static final class StubController implements ManagedFunctionSessionController {
        @Override
        public void checkConnection(io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot target, java.time.Instant deadline) {
            throw new AssertionError("Unused test capability: ManagedFunctionSessionController.checkConnection");
        }




        private final ManagedFunctionPlatform platform;

        private StubController(ManagedFunctionPlatform platform) {
            this.platform = platform;
        }

        @Override
        public ManagedFunctionPlatform platform() {
            return platform;
        }

        @Override
        public ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target) {
            return new ManagedFunctionSessionCapabilities(true, true, true, true, true,
                    Duration.ofHours(24), Duration.ofHours(24));
        }

        @Override
        public ManagedFunctionSessionView create(ManagedFunctionSessionCommand command) {
            return view(command.providerSessionId());
        }

        @Override
        public ManagedFunctionSessionView inspect(ManagedFunctionSessionSelector selector) {
            return view(selector.providerSessionId());
        }

        @Override
        public List<ManagedFunctionSessionView> list(ManagedFunctionSessionSelector selector) {
            return List.of();
        }

        @Override
        public ManagedFunctionSessionView updateLease(ManagedFunctionSessionCommand command) {
            return view(command.providerSessionId());
        }

        @Override
        public ManagedFunctionSessionView pause(ManagedFunctionSessionCommand command) {
            return view(command.providerSessionId());
        }

        @Override
        public ManagedFunctionSessionView resume(ManagedFunctionSessionCommand command) {
            return view(command.providerSessionId());
        }

        @Override
        public ManagedFunctionSessionView terminate(ManagedFunctionSessionCommand command) {
            return view(command.providerSessionId());
        }

        private ManagedFunctionSessionView view(String sessionId) {
            return new ManagedFunctionSessionView(sessionId, ManagedFunctionSessionState.ACTIVE,
                    null, null, null, null, null, null);
        }
    }
}
