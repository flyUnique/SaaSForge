package io.saasforge.app.credential.web;

import io.saasforge.app.web.response.WebResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Credential request bodies may contain secrets in malformed fields and parser diagnostics. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {CredentialController.class, ScopedCredentialEndpoint.class})
final class CredentialInputAdvice {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    WebResponse<Void> malformedInput() {
        return WebResponse.failure("BAD_REQUEST", "凭据请求格式无效");
    }
}
