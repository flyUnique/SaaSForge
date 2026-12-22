package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractTemplateDefinition;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractTemplateDefinitionCodecTest {
    @Test void nativeSnapshotsKeepExactLongAndDecimalValuesWithoutTheWebSerializationPolicy() {
        var codec=new ContractTemplateDefinitionCodec();
        var content=definition(Map.of("amount",new BigDecimal("12345678901234567890.1234567890123456789")));
        assertThat(codec.decode(codec.encode(content))).isEqualTo(content);
        assertThat(codec.snapshot(content).get("document")).isInstanceOf(Map.class);
        assertThat(((Map<?,?>)codec.snapshot(content).get("document")).get("templateId"))
                .isEqualTo(BigInteger.valueOf(Long.MAX_VALUE - 1));
        assertThat(codec.digest(content)).matches("[0-9a-f]{64}");
    }
    @Test void targetMetadataHasAnIndependentUtf8BudgetAndStrictCurrentSchema() {
        var codec=new ContractTemplateDefinitionCodec();
        assertThatThrownBy(()->codec.encode(definition(Map.of("blob","x".repeat(256*1024)))))
                .hasMessage("CONTRACT_METADATA_PAYLOAD_TOO_LARGE");
        assertThatThrownBy(()->codec.encode(definition(Map.of("blob","界".repeat(90000)))))
                .hasMessage("CONTRACT_METADATA_PAYLOAD_TOO_LARGE");
        var valid=codec.encode(definition(Map.of()));
        assertThatThrownBy(()->codec.decode(valid.substring(0,valid.length()-1)+",\"legacy\":true}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private static ContractTemplateDefinition definition(Map<String,Object> sample) {
        return new ContractTemplateDefinition("GENERIC","Generic","GENERIC",null,"v1",
                new ContractTemplateDefinition.DocumentPin(1L,Long.MAX_VALUE-1,Long.MAX_VALUE-2,Long.MAX_VALUE-3),
                Map.of("type","object"),List.of(),List.of(),sample,null,null,
                new ContractTemplateDefinition.TargetOptions(List.of(),List.of(),List.of()));
    }
}
