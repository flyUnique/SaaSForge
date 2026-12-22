package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class HttpXxlJobAdminClientTest {

    private TestAdminServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void logsInAndPostsJobInfoInsertWithCookie() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":200}");
        server.respond("/jobinfo/insert", 200, "{\"code\":200,\"content\":\"321\",\"data\":\"321\"}");

        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(),
                new tools.jackson.databind.json.JsonMapper(),
                properties(server.baseUrl())
        );

        XxlJobAdminResult result = client.add(job());

        assertThat(result.success()).isTrue();
        assertThat(result.jobId()).contains("321");
        assertThat(server.lastRequest("/jobinfo/insert").headers().firstValue("Cookie")).isPresent();
        assertThat(server.lastRequest("/jobinfo/insert").body()).contains(
                "jobGroup=7",
                "jobDesc=Cleanup",
                "executorHandler=saasforgeScheduledTaskHandler",
                "executorParam=%7B%22scheduleId%22%3A%22101%22%7D"
        );
    }

    @Test
    void returnsControlledFailureWhenLoginReturnsSensitiveMessage() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":500,\"msg\":\"credential abc\"}");

        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(),
                new tools.jackson.databind.json.JsonMapper(),
                properties(server.baseUrl())
        );

        XxlJobAdminResult result = client.add(job());

        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo("xxl-job admin request failed");
    }

    @Test
    void returnsControlledFailureWhenJobResponseContainsAuthorizationBearer() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":200}");
        server.respond("/jobinfo/insert", 200, "{\"code\":500,\"message\":\"Authorization: Bearer secret\"}");

        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(),
                new tools.jackson.databind.json.JsonMapper(),
                properties(server.baseUrl())
        );

        XxlJobAdminResult result = client.add(job());

        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo("xxl-job admin request failed");
    }

    @Test
    void rejectsOversizedJsonEvenWhenAdminReportsSuccess() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":200}");
        server.respond("/jobinfo/insert", 200,
                "{\"code\":200,\"content\":\"321\",\"padding\":\"" + "a".repeat(1024 * 1024) + "\"}");
        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(), new tools.jackson.databind.json.JsonMapper(), properties(server.baseUrl()));

        XxlJobAdminResult result = client.add(job());

        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo("xxl-job admin request failed");
    }

    @Test
    void postsJobInfoStartWithIdAndCookie() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":200}");
        server.respond("/jobinfo/start", 200, "{\"code\":200}");

        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(),
                new tools.jackson.databind.json.JsonMapper(),
                properties(server.baseUrl())
        );

        XxlJobAdminResult result = client.start("321");

        assertThat(result.success()).isTrue();
        assertThat(server.lastRequest("/jobinfo/start").headers().firstValue("Cookie")).isPresent();
        assertThat(server.lastRequest("/jobinfo/start").body()).isEqualTo("ids%5B%5D=321");
    }

    @Test
    void postsIdForUpdateStopAndDelete() {
        server = TestAdminServer.start();
        server.respond("/auth/doLogin", 200, "{\"code\":200}");
        server.respond("/jobinfo/update", 200, "{\"code\":200}");
        server.respond("/jobinfo/stop", 200, "{\"code\":200}");
        server.respond("/jobinfo/delete", 200, "{\"code\":200}");

        HttpXxlJobAdminClient client = new HttpXxlJobAdminClient(
                HttpClient.newHttpClient(),
                new tools.jackson.databind.json.JsonMapper(),
                properties(server.baseUrl())
        );

        assertThat(client.update("322", job()).success()).isTrue();
        assertThat(client.stop("323").success()).isTrue();
        assertThat(client.remove("324").success()).isTrue();

        assertThat(server.lastRequest("/jobinfo/update").body()).contains("id=322");
        assertThat(server.lastRequest("/jobinfo/stop").body()).isEqualTo("ids%5B%5D=323");
        assertThat(server.lastRequest("/jobinfo/delete").body()).isEqualTo("ids%5B%5D=324");
    }

    private static ScheduledTaskXxlJobProperties properties(String baseUrl) {
        ScheduledTaskXxlJobProperties properties = new ScheduledTaskXxlJobProperties();
        properties.getAdmin().setAddresses(baseUrl);
        properties.getAdmin().setUsername("admin");
        properties.getAdmin().setPassword("password");
        properties.getAdmin().setTimeout(Duration.ofSeconds(1));
        return properties;
    }

    private static XxlJobAdminJob job() {
        return new XxlJobAdminJob(
                7,
                "Cleanup",
                "saasforge",
                "CRON",
                "0 0 * * * ?",
                "DO_NOTHING",
                "FIRST",
                "saasforgeScheduledTaskHandler",
                "{\"scheduleId\":\"101\"}",
                "SERIAL_EXECUTION",
                60,
                1
        );
    }

    private static final class TestAdminServer implements AutoCloseable {

        private final HttpServer server;
        private final Map<String, Response> responses = new ConcurrentHashMap<>();
        private final Map<String, Request> requests = new ConcurrentHashMap<>();

        private TestAdminServer(HttpServer server) {
            this.server = server;
        }

        static TestAdminServer start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                TestAdminServer testServer = new TestAdminServer(server);
                server.createContext("/", testServer::handle);
                server.start();
                return testServer;
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            }
        }

        void respond(String path, int status, String body) {
            responses.put(path, new Response(status, body));
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        Request lastRequest(String path) {
            return requests.get(path);
        }

        private void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            requests.put(path, new Request(
                    HttpHeaders.of(exchange.getRequestHeaders(), (name, value) -> true),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
            ));
            Response response = responses.getOrDefault(path, new Response(404, "{}"));
            if ("/auth/doLogin".equals(path)) {
                exchange.getResponseHeaders().add("Set-Cookie", "XXL_JOB_LOGIN_IDENTITY=test-cookie; Path=/");
            }
            byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }

        private record Request(HttpHeaders headers, String body) {
        }

        private record Response(int status, String body) {
        }
    }
}
