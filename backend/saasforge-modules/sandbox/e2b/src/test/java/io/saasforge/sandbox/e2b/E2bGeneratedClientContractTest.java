package io.saasforge.sandbox.e2b;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class E2bGeneratedClientContractTest {

    @Test
    void generatedTypesExposeRequiredOfficialOperations() throws Exception {
        Class<?> control = Class.forName("io.saasforge.sandbox.e2b.generated.control.api.SandboxesApi");
        Class<?> envd = Class.forName("io.saasforge.sandbox.e2b.generated.envd.api.FilesApi");
        Class<?> process = Class.forName("process.ProcessOuterClass$StartRequest");
        Class<?> filesystem = Class.forName("filesystem.FilesystemOuterClass$CreateWatcherRequest");

        assertThat(methodNames(control)).contains(
                "sandboxesPost",
                "sandboxesSandboxIDGet",
                "v2SandboxesGet",
                "sandboxesSandboxIDTimeoutPost",
                "sandboxesSandboxIDPausePost",
                "sandboxesSandboxIDResumePost",
                "sandboxesSandboxIDDelete",
                "sandboxesSandboxIDMetricsGet",
                "sandboxesSandboxIDSnapshotsPost");
        assertThat(methodNames(envd)).contains("filesGet", "filesPost");
        assertThat(process.getMethod("getDefaultInstance").invoke(null)).isNotNull();
        assertThat(filesystem.getMethod("getDefaultInstance").invoke(null)).isNotNull();
    }

    private static Set<String> methodNames(Class<?> type) {
        return Arrays.stream(type.getMethods()).map(Method::getName).collect(Collectors.toSet());
    }
}
