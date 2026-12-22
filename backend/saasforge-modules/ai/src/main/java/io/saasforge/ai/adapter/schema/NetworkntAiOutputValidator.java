package io.saasforge.ai.adapter.schema;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiOutputValidationException;
import io.saasforge.ai.application.AiOutputValidationIssue;
import io.saasforge.ai.port.AiOutputValidator;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;

import java.util.Objects;

public class NetworkntAiOutputValidator implements AiOutputValidator {

    private final ObjectMapper objectMapper;
    private final SchemaRegistry schemaRegistry;

    public NetworkntAiOutputValidator(ObjectMapper objectMapper) {
        this(objectMapper, SchemaRegistry.withDialect(Draft202012.getInstance()));
    }

    NetworkntAiOutputValidator(ObjectMapper objectMapper, SchemaRegistry schemaRegistry) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.schemaRegistry = Objects.requireNonNull(schemaRegistry, "schemaRegistry must not be null");
    }

    @Override
    public void validate(JsonNode output, String outputJsonSchema) {
        if (output == null || outputJsonSchema == null || outputJsonSchema.isBlank()) {
            throw new AiOutputValidationException();
        }
        try {
            Schema schema = schemaRegistry.getSchema(objectMapper.readTree(outputJsonSchema));
            var issues = schema.validate(output).stream()
                    .map(error -> new AiOutputValidationIssue(
                            error.getSchemaLocation().getFragment().toString(), error.getKeyword()))
                    .distinct().limit(10).toList();
            if (!issues.isEmpty()) {
                throw new AiOutputValidationException(issues);
            }
        } catch (AiOutputValidationException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new AiOutputValidationException();
        }
    }
}
