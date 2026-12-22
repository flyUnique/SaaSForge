package io.saasforge.fileparsing.core.toolflow;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseFlowConfigurationEqualityTest {
    @Test void exactJsonNumbersSurviveStorageWithoutCoercingStringsOrLosingLargeIntegerPrecision() {
        assertThat(FileParseFlowContracts.sameValues(Map.of("limit",1024),Map.of("limit",BigInteger.valueOf(1024)))).isTrue();
        assertThat(FileParseFlowContracts.sameValues(Map.of("limit",1024L),Map.of("limit",new BigDecimal("1024.00")))).isTrue();
        assertThat(FileParseFlowContracts.sameValues(Map.of("limit",1024),Map.of("limit","1024"))).isFalse();
        assertThat(FileParseFlowContracts.sameValues(Map.of("id",new BigInteger("9007199254740992")),Map.of("id",new BigInteger("9007199254740993")))).isFalse();
        assertThat(FileParseFlowContracts.sameValues(Map.of("values",List.of(1,2)),Map.of("values",List.of(2,1)))).isFalse();
    }
}
