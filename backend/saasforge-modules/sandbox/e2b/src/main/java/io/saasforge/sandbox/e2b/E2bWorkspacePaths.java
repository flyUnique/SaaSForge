package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

final class E2bWorkspacePaths {
    private E2bWorkspacePaths() { }

    static String absolute(SandboxWorkspacePath path) {
        return path.value().equals(".") ? "/workspace" : "/workspace/" + path.value();
    }

    static SandboxWorkspacePath relative(String providerPath) {
        if (providerPath.equals("/workspace")) { return new SandboxWorkspacePath("."); }
        if (!providerPath.startsWith("/workspace/")) {
            throw new IllegalArgumentException("E2B file result is outside the workspace");
        }
        return new SandboxWorkspacePath(providerPath.substring("/workspace/".length()));
    }
}
