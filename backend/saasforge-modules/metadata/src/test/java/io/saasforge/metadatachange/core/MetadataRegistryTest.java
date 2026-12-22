package io.saasforge.metadatachange.core;


import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataRegistryTest {
    @Test void duplicateResourceTypeOrMissingAuthorizationRejected() {
        MetadataResourceSchema schema = schema();
        var policy = mock(MetadataResourceAccessPolicy.class);
        when(policy.resourceType()).thenReturn("CONFIG");
        assertThatThrownBy(() -> new MetadataResourceRegistry(List.of(schema, schema), List.of(policy)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataResourceRegistry(List.of(schema), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new MetadataResourceRegistry(List.of(schema), List.of(policy)).schema("CONFIG").canRestore(2)).isFalse();
    }
    private MetadataResourceSchema schema() {
        return new MetadataResourceSchema() {
            public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT,io.saasforge.metadata.MetadataScope.GLOBAL),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null); }

            public String resourceType() { return "CONFIG"; }
            public boolean canRestore(int version) { return version == 1; }
            public MetadataSnapshot encode(int version, String json) {
                if (!canRestore(version)) throw new IllegalArgumentException("Unsupported schema");
                return new MetadataSnapshotCodec().encode(version, json, Set.of("mode"));
            }
        };
    }
}
