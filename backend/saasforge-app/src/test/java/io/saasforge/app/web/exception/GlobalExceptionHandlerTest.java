package io.saasforge.app.web.exception;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;
import io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void internalErrorLogIncludesEndpointPatternWithoutQueryString(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/v1/log-test/9001")
                        .queryParam("token", "sensitive-token")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        assertThat(output.getOut())
                .contains("Unhandled web exception")
                .contains("endpoint=GET /api/v1/log-test/{id}")
                .doesNotContain("sensitive-token");
    }

    @Test
    void fileParseInputRejectionReturnsStableClientError() throws Exception {
        mockMvc.perform(get("/api/v1/file-parse-input-rejected")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_PARSE_IMAGE_DAMAGED"))
                .andExpect(jsonPath("$.message").value("image cannot be decoded"));
    }

    @Test
    void rejectedExchangeSqlReturnsActionableClientError() throws Exception {
        mockMvc.perform(get("/api/v1/data-exchange/sql-rejected")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EXCHANGE_SQL_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value(
                        "SQL 未通过安全校验，请检查数据源允许的表、函数和租户隔离条件"));
    }

    @Test
    void multipartUploadSizeExceedingConfiguredLimitReturnsPayloadTooLarge() throws Exception {
        mockMvc.perform(get("/api/v1/multipart-upload-too-large")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"))
                .andExpect(jsonPath("$.message").value("upload file exceeds configured size limit"))
                .andExpect(jsonPath("$.details.maxBytes").value(10_485_760));
    }

    @Controller
    private static class FailingController {

        @GetMapping("/api/v1/log-test/{id}")
        String fail(@PathVariable String id) {
            throw new IllegalStateException("boom " + id);
        }

        @GetMapping("/api/v1/file-parse-input-rejected")
        String rejectFileParseInput() {
            throw new FileParseInputRejectedException("FILE_PARSE_IMAGE_DAMAGED", "image cannot be decoded");
        }

        @GetMapping("/api/v1/data-exchange/sql-rejected")
        String rejectExchangeSql() {
            throw new SqlQueryExecutionException("EXCHANGE_SQL_VALIDATION_FAILED");
        }

        @GetMapping("/api/v1/multipart-upload-too-large")
        String multipartUploadTooLarge() {
            throw new MaxUploadSizeExceededException(10_485_760L);
        }
    }
}
