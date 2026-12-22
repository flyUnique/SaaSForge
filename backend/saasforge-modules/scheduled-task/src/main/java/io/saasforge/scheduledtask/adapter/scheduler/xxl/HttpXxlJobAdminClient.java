package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class HttpXxlJobAdminClient implements XxlJobAdminClient {

    private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final ScheduledTaskXxlJobProperties properties;

    public HttpXxlJobAdminClient(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            ScheduledTaskXxlJobProperties properties
    ) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public XxlJobAdminResult add(XxlJobAdminJob job) {
        return withLogin("/jobinfo/insert", jobForm(job), true);
    }

    @Override
    public XxlJobAdminResult update(String jobId, XxlJobAdminJob job) {
        Map<String, String> form = jobForm(job);
        form.put("id", jobId);
        return withLogin("/jobinfo/update", form, false);
    }

    @Override
    public XxlJobAdminResult start(String jobId) {
        return withLogin("/jobinfo/start", Map.of("ids[]", jobId), false);
    }

    @Override
    public XxlJobAdminResult stop(String jobId) {
        return withLogin("/jobinfo/stop", Map.of("ids[]", jobId), false);
    }

    @Override
    public XxlJobAdminResult remove(String jobId) {
        return withLogin("/jobinfo/delete", Map.of("ids[]", jobId), false);
    }

    private XxlJobAdminResult withLogin(String path, Map<String, String> form, boolean expectsJobId) {
        try {
            LoginResponse login = login();
            if (!login.success()) {
                return XxlJobAdminResult.failure(login.message());
            }
            HttpResponse<byte[]> response = post(path, form, login.cookie());
            if (!isSuccessStatus(response.statusCode())) {
                return XxlJobAdminResult.failure("xxl-job admin request failed");
            }
            return parseResult(response.body(), expectsJobId);
        } catch (IOException exception) {
            return XxlJobAdminResult.failure("xxl-job admin request failed");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return XxlJobAdminResult.failure("xxl-job admin request interrupted");
        } catch (IllegalArgumentException exception) {
            return XxlJobAdminResult.failure("xxl-job admin request configuration is invalid");
        }
    }

    private LoginResponse login() throws IOException, InterruptedException {
        HttpResponse<byte[]> response = post("/auth/doLogin", Map.of(
                "userName", nullToEmpty(properties.getAdmin().getUsername()),
                "password", nullToEmpty(properties.getAdmin().getPassword())
        ), null);
        if (!isSuccessStatus(response.statusCode())) {
            return LoginResponse.failure("xxl-job admin login failed");
        }
        XxlJobAdminResult result = parseResult(response.body(), false);
        if (!result.success()) {
            return LoginResponse.failure(result.message());
        }
        return LoginResponse.success(cookie(response));
    }

    private HttpResponse<byte[]> post(String path, Map<String, String> form, String cookie)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(resolve(path))
                .timeout(timeout())
                .header("Content-Type", FORM_CONTENT_TYPE)
                .POST(HttpRequest.BodyPublishers.ofString(formBody(form)));
        if (cookie != null && !cookie.isBlank()) {
            request.header("Cookie", cookie);
        }
        return httpClient.send(request.build(), BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
    }

    private XxlJobAdminResult parseResult(byte[] body, boolean expectsJobId) {
        try {
            JsonNode root = objectMapper.readTree(body);
            int code = root.path("code").asInt(root.path("status").asInt(-1));
            boolean success = code == 200 || code == 0;
            if (!success) {
                return XxlJobAdminResult.failure("xxl-job admin request failed");
            }
            if (expectsJobId) {
                return XxlJobAdminResult.success(firstText(root, "content", "data"));
            }
            return XxlJobAdminResult.succeeded();
        } catch (JacksonException exception) {
            return XxlJobAdminResult.failure("xxl-job admin request failed");
        }
    }

    private URI resolve(String path) {
        String addresses = properties.getAdmin().getAddresses();
        if (addresses == null || addresses.isBlank()) {
            throw new IllegalArgumentException("xxl-job admin addresses must not be blank");
        }
        String baseUrl = addresses.split(",", 2)[0].trim();
        return URI.create(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) + path : baseUrl + path);
    }

    private Duration timeout() {
        Duration timeout = properties.getAdmin().getTimeout();
        return timeout == null ? Duration.ofSeconds(3) : timeout;
    }

    private static Map<String, String> jobForm(XxlJobAdminJob job) {
        Objects.requireNonNull(job, "job must not be null");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("jobGroup", Integer.toString(job.jobGroup()));
        form.put("jobDesc", nullToEmpty(job.jobDesc()));
        form.put("author", nullToEmpty(job.author()));
        form.put("scheduleType", nullToEmpty(job.scheduleType()));
        form.put("scheduleConf", nullToEmpty(job.scheduleConf()));
        form.put("misfireStrategy", nullToEmpty(job.misfireStrategy()));
        form.put("executorRouteStrategy", nullToEmpty(job.executorRouteStrategy()));
        form.put("executorHandler", nullToEmpty(job.executorHandler()));
        form.put("executorParam", nullToEmpty(job.executorParam()));
        form.put("executorBlockStrategy", nullToEmpty(job.executorBlockStrategy()));
        form.put("executorTimeout", Integer.toString(job.executorTimeout()));
        form.put("executorFailRetryCount", Integer.toString(job.executorFailRetryCount()));
        form.put("glueType", "BEAN");
        form.put("alarmEmail", "");
        form.put("childJobId", "");
        return form;
    }

    private static String formBody(Map<String, String> form) {
        return form.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .reduce((left, right) -> left + "&" + right)
                .orElse("");
    }

    private static String encode(String value) {
        return URLEncoder.encode(nullToEmpty(value), StandardCharsets.UTF_8);
    }

    private static String cookie(HttpResponse<byte[]> response) {
        List<String> values = response.headers().allValues("Set-Cookie");
        return values.stream()
                .map(value -> value.split(";", 2)[0])
                .filter(value -> !value.isBlank())
                .reduce((left, right) -> left + "; " + right)
                .orElse(null);
    }

    private static String firstText(JsonNode root, String... names) {
        for (String name : names) {
            JsonNode value = root.path(name);
            if (!value.isMissingNode() && !value.isNull() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return null;
    }

    private static boolean isSuccessStatus(int statusCode) {
        return statusCode >= 200 && statusCode < 300;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record LoginResponse(boolean success, String cookie, String message) {

        private static LoginResponse success(String cookie) {
            return new LoginResponse(true, cookie, "");
        }

        private static LoginResponse failure(String message) {
            return new LoginResponse(false, null, message);
        }
    }
}
