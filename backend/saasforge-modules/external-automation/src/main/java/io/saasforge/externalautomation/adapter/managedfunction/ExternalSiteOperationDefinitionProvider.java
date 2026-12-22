package io.saasforge.externalautomation.adapter.managedfunction;

import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Registers external-automation as a single managed function code. Site fields (site code,
 * operation code, credential binding, ...) live entirely inside the managed {@code input} map;
 * the generic managed-function envelope never carries site semantics at its top level.
 */
public class ExternalSiteOperationDefinitionProvider implements FunctionDefinitionProvider {

    public static final String FUNCTION_CODE = "external.site-operation";

    private static final int MAX_PAYLOAD_BYTES = 256 * 1024;

    @Override
    public List<FunctionDefinition> definitions() {
        return List.of(new FunctionDefinition(
                FUNCTION_CODE,
                Set.of(InvocationMode.SYNC, InvocationMode.ASYNC),
                Set.of(
                        ManagedFunctionTransport.DIRECT_HTTP,
                        ManagedFunctionTransport.ALIYUN_FC,
                        ManagedFunctionTransport.TENCENT_SCF,
                        ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH,
                        ManagedFunctionTransport.LOCAL
                ),
                Duration.ofSeconds(60),
                MAX_PAYLOAD_BYTES,
                MAX_PAYLOAD_BYTES,
                ExternalSiteOperationDefinitionProvider::validInput,
                ExternalSiteOperationDefinitionProvider::validOutput
        ));
    }

    private static boolean validInput(Map<String, Object> input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        return hasText(input.get("site_code"));
    }

    private static boolean validOutput(Map<String, Object> output) {
        if (output == null || output.isEmpty()) {
            return false;
        }
        return hasText(output.get("outcome")) && hasText(output.get("summary"));
    }

    private static boolean hasText(Object value) {
        return value instanceof String text && !text.isBlank();
    }
}
