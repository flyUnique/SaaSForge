package io.saasforge.fileparsing.core.business;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseBusinessContextTest {
    @Test void actualFlowChildOriginIsAnExecutionReference() {
        var value=FileParseBusinessContext.forExecution(10L,7L,9L,null,"async-job:123/attempt:2");
        assertThat(value.executionReference()).isEqualTo("async-job:123/attempt:2");
        assertThat(value.sessionId()).isNull();
        assertThatThrownBy(() -> FileParseBusinessContext.forExecution(10L,7L,9L,null,"https://untrusted/attempt:2"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseBusinessContext.forExecution(10L,7L,9L,null,"async-job:0/attempt:2"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
