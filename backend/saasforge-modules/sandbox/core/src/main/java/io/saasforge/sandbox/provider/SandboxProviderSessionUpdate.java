package io.saasforge.sandbox.provider;

import java.util.Objects;

public sealed interface SandboxProviderSessionUpdate extends AutoCloseable
        permits SandboxProviderSessionUpdate.Unchanged,
                SandboxProviderSessionUpdate.Replace,
                SandboxProviderSessionUpdate.Clear {

    @Override
    void close();

    record Unchanged() implements SandboxProviderSessionUpdate {

        @Override
        public void close() {
        }
    }

    record Replace(SandboxProviderSessionMaterial material) implements SandboxProviderSessionUpdate {

        public Replace {
            Objects.requireNonNull(material, "material must not be null");
        }

        @Override
        public void close() {
            material.close();
        }
    }

    record Clear() implements SandboxProviderSessionUpdate {

        @Override
        public void close() {
        }
    }
}
