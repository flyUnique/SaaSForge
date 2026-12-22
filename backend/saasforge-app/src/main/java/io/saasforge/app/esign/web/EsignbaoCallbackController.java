package io.saasforge.app.esign.web;

import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.esign.application.EsignCallbackApplicationService;
import io.saasforge.esign.application.command.HandleEsignCallbackCommand;
import io.saasforge.esign.domain.EsignProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/esign/providers/esignbao/callback")
public class EsignbaoCallbackController {

    private static final int MAX_CALLBACK_BODY_BYTES = 1024 * 1024;

    private final ObjectProvider<EsignCallbackApplicationService> callbackServiceProvider;

    public EsignbaoCallbackController(
            ObjectProvider<EsignCallbackApplicationService> callbackServiceProvider
    ) {
        this.callbackServiceProvider = Objects.requireNonNull(callbackServiceProvider,
                "callbackServiceProvider must not be null");
    }

    @PublicApi
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public WebResponse<Void> callback(HttpServletRequest request) throws IOException {
        HandleEsignCallbackCommand command = new HandleEsignCallbackCommand(
                EsignProvider.ESIGNBAO,
                headers(request),
                queryParameters(request),
                BoundedRequestBodyReader.read(request, MAX_CALLBACK_BODY_BYTES)
        );
        callbackService().handle(command);
        return WebResponse.success(null);
    }

    private EsignCallbackApplicationService callbackService() {
        return FeatureAvailability.require(
                callbackServiceProvider,
                "ESIGN_FEATURE_UNAVAILABLE",
                "e-sign feature is not configured"
        );
    }

    private static Map<String, String> headers(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name, request.getHeader(name));
        }
        return headers;
    }

    private static Map<String, List<String>> queryParameters(HttpServletRequest request) {
        String queryString = request.getQueryString();
        if (queryString == null || queryString.isBlank()) {
            return Map.of();
        }
        Map<String, List<String>> mutableParameters = new LinkedHashMap<>();
        for (String pair : queryString.split("&", -1)) {
            if (pair.isBlank()) {
                continue;
            }
            int separator = pair.indexOf('=');
            String name = separator >= 0 ? pair.substring(0, separator) : pair;
            String value = separator >= 0 ? pair.substring(separator + 1) : "";
            mutableParameters.computeIfAbsent(decodeQueryPart(name), ignored -> new ArrayList<>())
                    .add(decodeQueryPart(value));
        }
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        mutableParameters.forEach((name, values) -> parameters.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(parameters);
    }

    private static String decodeQueryPart(String value) {
        return UriUtils.decode(value, StandardCharsets.UTF_8);
    }
}
