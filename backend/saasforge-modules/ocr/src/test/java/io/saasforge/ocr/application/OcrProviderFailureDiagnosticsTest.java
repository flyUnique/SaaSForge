package io.saasforge.ocr.application;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrProviderFailureDiagnosticsTest {

    @Test
    void logsTheHttpStatusWhilePreservingSafePublicErrorsAndKnownOutcome() {
        for (int status : new int[]{400, 401, 403, 429, 503}) {
            boolean retryable = status == 429 || status >= 500;
            String logs = observe(new ProviderException("HUAWEI_HTTP_" + status,
                    "fixture-private-body https://fixture.invalid/?sign=fixture-secret", retryable, true), retryable, true);
            assertThat(logs).contains("providerHttpStatus=" + status);
            assertThat(logs).doesNotContain("fixture-private-body", "fixture-secret", "https://", "HUAWEI_HTTP_");
        }
    }

    @Test
    void neverLogsArbitraryProviderErrorCodesOrInventsAnHttpStatus() {
        for (String code : new String[]{null, "HUAWEI_TIMEOUT", "HUAWEI_HTTP_700", "HUAWEI_HTTP_403\nfixture-secret"}) {
            String logs = observe(new ProviderException(code, "fixture-private-body", true, false), true, false);
            assertThat(logs).contains("providerHttpStatus=UNKNOWN");
            assertThat(logs).doesNotContain("fixture-private-body", "fixture-secret", "HUAWEI_TIMEOUT", "HUAWEI_HTTP_");
        }
    }

    private static String observe(ProviderException failure, boolean retryable, boolean outcomeKnown) {
        Logger logger = (Logger) LoggerFactory.getLogger(SynchronousOcrRecognitionService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            OcrProvider provider = new OcrProvider() {
                @Override public String providerCode() { return "huawei"; }
                @Override public OcrProviderResult recognize(OcrProviderRequest request) { throw failure; }
            };
            var service = new SynchronousOcrRecognitionService(provider);
            assertThatThrownBy(() -> service.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                    URI.create("https://fixture.invalid/input.png?sign=fixture-secret"), "fixture-private-name.png", "image/png")))
                    .isInstanceOfSatisfying(OcrCapabilityException.class, error -> {
                        assertThat(error.errorCode()).isEqualTo(retryable ? "OCR_PROVIDER_UNAVAILABLE" : "OCR_PROVIDER_REJECTED");
                        assertThat(error.retryable()).isEqualTo(retryable);
                        assertThat(error.outcomeKnown()).isEqualTo(outcomeKnown);
                        assertThat(error.getMessage()).doesNotContain("fixture-secret", "fixture-private-body");
                    });
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
