package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;
import java.util.Set;

/** No document body, scoped identity override, credentials or callback capability enters a Job payload. */
public record FileParseFlowNodeJobPayload(Long flowRunId,Long nodeId) {
    public static final String VERSION="file-parse-flow-node/v1";
    public FileParseFlowNodeJobPayload { flowRunId=FileParseFlowContracts.positiveId(flowRunId);nodeId=FileParseFlowContracts.positiveId(nodeId); }
    public Map<String,Object> toPayload() { return Map.of("schemaVersion",VERSION,"flowRunId",flowRunId.toString(),"nodeId",nodeId.toString()); }
    public static FileParseFlowNodeJobPayload parse(Map<String,Object> values) {
        if(!values.keySet().equals(Set.of("schemaVersion","flowRunId","nodeId")) || !VERSION.equals(values.get("schemaVersion")))throw new IllegalArgumentException("invalid node Job payload contract");
        return new FileParseFlowNodeJobPayload(id(values.get("flowRunId")),id(values.get("nodeId")));
    }
    private static Long id(Object value) {
        if(!(value instanceof String text) || !text.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("canonical string Job reference required");
        try {return FileParseFlowContracts.positiveId(Long.valueOf(text));}catch(NumberFormatException invalid) {throw new IllegalArgumentException("invalid node Job identity");}
    }
}
