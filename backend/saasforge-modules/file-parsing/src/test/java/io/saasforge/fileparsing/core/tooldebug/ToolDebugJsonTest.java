package io.saasforge.fileparsing.core.tooldebug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolDebugJsonTest {
    @Test
    void boundedRequestCanonicalizationRejectsExtremeExponentsInsideASmallHeap() throws Exception {
        for (String value : new String[] {"1e999999999", "1e-999999999"}) {
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx48m", "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                    Probe.class.getName(), value).redirectErrorStream(true).start();
            boolean finished = process.waitFor(15, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly();
            assertThat(finished).as("numeric budget must reject without expensive decimal expansion").isTrue();
            assertThat(process.exitValue()).as(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isZero();
        }
    }

    @Test
    void retainsExactCanonicalValuesAndAllowsOrdinaryStringsNearTheActualByteBudget() throws Exception {
        var value = JsonContractSupport.strictMapper().readTree("{\"fraction\":9007199254740993.123456789,\"whole\":1e3,\"text\":\"汉字\\n\\\"\"}");
        assertThat(canonical(value, 262144)).containsExactly(CanonicalJson.toCanonicalBytes(value));
        var text = JsonContractSupport.strictMapper().createObjectNode().put("text", "a".repeat(100000));
        assertThat(canonical(text, 100011)).hasSize(100011);
        assertThatThrownBy(() -> canonical(text, 100010)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void totalDocumentBudgetRejectsManyIndividuallyBoundedNumbers() {
        var values = JsonContractSupport.strictMapper().createArrayNode();
        for (int index = 0; index < 4; index++) values.add(JsonContractSupport.strictMapper().readTree("1e100000"));
        assertThatThrownBy(() -> canonical(values, 262144)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] canonical(JsonNode value, int maximum) {
        return ToolDebugJson.canonicalBytes(value, maximum);
    }

    public static final class Probe {
        public static void main(String[] arguments) throws Exception {
            var value = JsonContractSupport.strictMapper().readTree("{\"input\":{\"value\":" + arguments[0] + "}}");
            try {
                canonical(value, 262144);
                System.exit(2);
            } catch (IllegalArgumentException expectedBudgetRejection) {
                System.exit(0);
            } catch (OutOfMemoryError unboundedExpansion) {
                System.out.println("Numeric expansion reached heap allocation before the contract budget");
                System.exit(3);
            }
        }
    }
}
