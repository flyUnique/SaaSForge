package io.saasforge.app.web.response;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WebResponseTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void failureResponseCarriesDetailsAndTraceId() {
        WebResponse<Void> response = WebResponse.failure(
                "WORKFLOW_FORM_VALIDATION_FAILED",
                "form validation failed",
                Map.of("fieldErrors", List.of(Map.of("field", "companyNameEn")))
        );

        assertThat(response.success()).isFalse();
        assertThat(response.details()).containsKey("fieldErrors");
        assertThat(response.traceId()).isNotBlank();
    }

    @Test
    void absentDetailsSerializeAsEmptyObject() throws Exception {
        String json = objectMapper.writeValueAsString(WebResponse.failure("BAD_REQUEST", "bad request"));

        assertThat(objectMapper.readTree(json).path("details").isObject()).isTrue();
        assertThat(objectMapper.readTree(json).path("details").isEmpty()).isTrue();
    }

    @Test
    void globalHandlerPreservesStructuredDetails() {
        ApplicationException exception = new ApplicationException(
                ErrorType.BUSINESS,
                "WORKFLOW_FORM_VALIDATION_FAILED",
                "form validation failed",
                Map.of("fieldErrors", List.of(Map.of("field", "companyNameEn", "code", "REQUIRED")))
        );

        ResponseEntity<WebResponse<Void>> response =
                new GlobalExceptionHandler().handleApplicationException(exception);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().details()).containsKey("fieldErrors");
    }
}
