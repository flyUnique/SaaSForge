package io.saasforge.sandbox.provider;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxWorkspaceRootTest {
    @Test
    void rootWatchAcceptsWorkspaceRelativeDescendantsButSubdirectoryWatchDoesNot() {
        var event = new SandboxProviderViews.SandboxFileWatchEvent(1,
                new SandboxProviderRequests.SandboxWorkspacePath("nested/file"), "MODIFIED",
                "sha256:" + "a".repeat(64), false, java.time.Instant.EPOCH);
        assertThat(new SandboxProviderViews.SandboxFileWatch(new SandboxProviderRequests.SandboxWorkspacePath("."),
                "watch-root", 1, true, false, java.util.List.of(event)).events()).containsExactly(event);
        assertThatThrownBy(() -> new SandboxProviderViews.SandboxFileWatch(
                new SandboxProviderRequests.SandboxWorkspacePath("other"), "watch-other", 1, true, false,
                java.util.List.of(event))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void representsTheWorkspaceRootWithoutAllowingTraversalAliases() {
        assertThat(new SandboxProviderRequests.SandboxWorkspacePath(".").value()).isEqualTo(".");
        for (String path : new String[]{"/", "../", "a/../b", "a/./b", "a/", "C:/file"}) {
            assertThatThrownBy(() -> new SandboxProviderRequests.SandboxWorkspacePath(path))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
