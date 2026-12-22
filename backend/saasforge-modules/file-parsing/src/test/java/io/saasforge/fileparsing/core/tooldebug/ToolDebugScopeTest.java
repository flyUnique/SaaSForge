package io.saasforge.fileparsing.core.tooldebug;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolDebugScopeTest {
    @Test void requiresAllThreeTrustedScopeDimensions() {
        assertThatThrownBy(() -> new ToolDebugScope(null, 10L, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ToolDebugScope(7L, null, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ToolDebugScope(7L, 10L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new ToolDebugScope(7L, 10L, 9L)).isNotEqualTo(new ToolDebugScope(7L, 10L, 11L));
    }
}
