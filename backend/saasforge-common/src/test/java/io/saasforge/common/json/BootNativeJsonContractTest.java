package io.saasforge.common.json;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class BootNativeJsonContractTest {
    @Test
    void ownedJsonContractsUseNativeJacksonThreeMapper() {
        assertThat(JsonContractSupport.strictMapper()).isInstanceOf(JsonMapper.class);
    }
}
