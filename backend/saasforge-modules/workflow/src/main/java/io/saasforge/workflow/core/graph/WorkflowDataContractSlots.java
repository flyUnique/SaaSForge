package io.saasforge.workflow.core.graph;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Stable graph identities, deliberately independent of expression field-path grammar. */
final class WorkflowDataContractSlots {
    private WorkflowDataContractSlots() {
    }

    static String input(String nodeKey) { return "in:" + segment(nodeKey); }
    static String execution(String nodeKey) { return "exec:" + segment(nodeKey); }
    static String port(String nodeKey, String portKey) { return "port:" + segment(nodeKey) + ":" + segment(portKey); }
    static String arrival(String edgeKey) { return "arrival:" + segment(edgeKey); }

    static void requireId(String id) {
        WorkflowDataContractSources.requireKey(id);
        int colon = id.indexOf(':');
        if (colon < 0) throw WorkflowDataContractSources.invalid();
        String prefix = id.substring(0, colon);
        int segments = switch (prefix) {
            case "in", "exec", "arrival" -> 1;
            case "port" -> 2;
            default -> throw WorkflowDataContractSources.invalid();
        };
        byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
        int offset = colon + 1;
        for (int index = 0; index < segments; index++) {
            if (offset >= bytes.length || bytes[offset] < '1' || bytes[offset] > '9') throw WorkflowDataContractSources.invalid();
            int length = 0;
            while (offset < bytes.length && bytes[offset] != ':') {
                int digit = bytes[offset++] - '0';
                if (digit < 0 || digit > 9 || length > bytes.length / 10) throw WorkflowDataContractSources.invalid();
                length = length * 10 + digit;
                if (length > bytes.length) throw WorkflowDataContractSources.invalid();
            }
            if (offset >= bytes.length || length > bytes.length - ++offset) throw WorkflowDataContractSources.invalid();
            String value = new String(bytes, offset, length, StandardCharsets.UTF_8);
            WorkflowDataContractSources.requireKey(value);
            if (!Arrays.equals(value.getBytes(StandardCharsets.UTF_8), Arrays.copyOfRange(bytes, offset, offset + length))) {
                throw WorkflowDataContractSources.invalid();
            }
            offset += length;
            if (index + 1 < segments && (offset >= bytes.length || bytes[offset++] != ':')) throw WorkflowDataContractSources.invalid();
        }
        if (offset != bytes.length) throw WorkflowDataContractSources.invalid();
    }

    private static String segment(String value) {
        WorkflowDataContractSources.requireKey(value);
        return value.getBytes(StandardCharsets.UTF_8).length + ":" + value;
    }
}
