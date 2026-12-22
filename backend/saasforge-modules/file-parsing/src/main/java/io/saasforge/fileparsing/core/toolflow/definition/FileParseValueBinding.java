package io.saasforge.fileparsing.core.toolflow.definition;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.JsonNode;

import java.util.Objects;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({@JsonSubTypes.Type(value = FileParseValueBinding.Reference.class, name = "REFERENCE"),
        @JsonSubTypes.Type(value = FileParseValueBinding.Constant.class, name = "CONSTANT"),
        @JsonSubTypes.Type(value = FileParseEvalDefinition.class, name = "EVAL")})
public sealed interface FileParseValueBinding permits FileParseValueBinding.Reference, FileParseValueBinding.Constant, FileParseEvalDefinition {
    enum From { STAGE_INPUT, ITEM, NODE_OUTPUT }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Reference(From from, String pointer, String node, String loop, Boolean optional,
            @JsonProperty("default") JsonNode defaultValue) implements FileParseValueBinding {
        public Reference {
            Objects.requireNonNull(from, "reference source");
            pointer = FileParseFlowContracts.pointer(pointer);
            if ((from == From.NODE_OUTPUT) != (node != null) || from != From.ITEM && loop != null)
                throw new IllegalArgumentException("reference requires its exact source identity");
            if (node != null) node = FileParseFlowContracts.id(node);
            if (loop != null) loop = FileParseFlowContracts.id(loop);
            if (Boolean.TRUE.equals(optional) && defaultValue == null)
                throw new IllegalArgumentException("optional binding requires an explicit default");
            if (defaultValue != null) {
                if (!Boolean.TRUE.equals(optional)) throw new IllegalArgumentException("default requires an optional binding");
                defaultValue = FileParseFlowContracts.json(defaultValue, 262144);
            }
        }
        @Override public JsonNode defaultValue() { return defaultValue == null ? null : defaultValue.deepCopy(); }
    }
    record Constant(JsonNode value) implements FileParseValueBinding {
        public Constant { value = FileParseFlowContracts.json(value, 262144); }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
}
