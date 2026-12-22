package io.saasforge.app.im.provider;

import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/im/provider-callbacks")
final class ImProviderCallbackController {
    private final ObjectProvider<ImProviderRuntime> runtime;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    ImProviderCallbackController(ObjectProvider<ImProviderRuntime> runtime) { this(runtime, Clock.systemUTC()); }

    ImProviderCallbackController(ObjectProvider<ImProviderRuntime> runtime, Clock clock) {
        this.runtime = runtime;
        this.clock = clock;
    }

    @PublicApi
    @RequestMapping(value = "/{channelKey}", method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<String> callback(@PathVariable String channelKey, HttpServletRequest request) throws IOException {
        var service = runtime.getIfAvailable();
        if (service == null) { return ResponseEntity.status(503).build(); }
        if (!channelKey.matches("[a-f0-9-]{36}")) { return ResponseEntity.status(401).build(); }
        ImProviderAdapter.Webhook callback;
        try {
            callback = new ImProviderAdapter.Webhook(request.getMethod(), headers(request), query(request.getQueryString()),
                    BoundedRequestBodyReader.read(request, 65536), clock.instant());
        } catch (IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().build();
        }
        var response = service.callback(channelKey, callback);
        return ResponseEntity.status(response.status()).contentType(MediaType.parseMediaType(response.contentType()))
                .header("Cache-Control", "no-store").body(response.body());
    }

    private static Map<String, String> headers(HttpServletRequest request) {
        var headers = new LinkedHashMap<String, String>();
        for (String name : Collections.list(request.getHeaderNames())) {
            var values = Collections.list(request.getHeaders(name));
            if (values.size() != 1 || values.getFirst().length() > 8192) { throw new IllegalArgumentException(); }
            headers.put(name, values.getFirst());
        }
        return headers;
    }

    private static Map<String, String> query(String raw) {
        if (raw == null || raw.isEmpty()) { return Map.of(); }
        if (raw.length() > 8192) { throw new IllegalArgumentException(); }
        var query = new LinkedHashMap<String, String>();
        for (String pair : raw.split("&")) {
            String[] field = pair.split("=", 2);
            if (field.length != 2 || query.putIfAbsent(URLDecoder.decode(field[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(field[1], StandardCharsets.UTF_8)) != null) { throw new IllegalArgumentException(); }
        }
        return query;
    }
}
