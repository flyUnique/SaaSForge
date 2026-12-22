package io.saasforge.managedfunction.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.adapter.local.DemoEchoFunctionDefinitionProvider;
import io.saasforge.managedfunction.adapter.local.DemoEchoLocalExecutor;
import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.adapter.remote.DirectHttpRemoteFunctionInvoker;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.security.AppContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionServiceRemoteSyncTest {

    private HttpServer server;
    private ManagedFunctionService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/invoke", exchange -> {
            byte[] response = """
                    {
                      "schemaVersion":"v1",
                      "functionCode":"demo.echo",
                      "invocationCode":"inv-remote-00000001",
                      "executionStatus":"COMPLETED",
                      "runtimeRequestId":"runtime-http-1",
                      "output":{"message":"hello-remote"},
                      "error":null
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();

        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/invoke");
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.LogicalFunctionProperties logical = new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion("v1");
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("http-default");
        target.setPlatform("GENERIC");
        target.setTransport("DIRECT_HTTP");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("SYNC");
        target.setWeight(1);
        target.setEnabled(true);
        target.setEndpoint(endpoint.toString());
        target.setTimeout(Duration.ofSeconds(5));
        logical.setTargets(List.of(target));
        properties.setLogicalFunctions(Map.of("demo.echo", logical));
        properties.setAllowInsecureHttp(true);
        properties.validate();
        Clock clock = Clock.fixed(Instant.parse("2026-07-24T15:00:00Z"), ZoneOffset.UTC);

        ManagedFunctionEnvelopeCodec codec = new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        service = new ManagedFunctionService(
                new FunctionDefinitionRegistry(List.of(new DemoEchoFunctionDefinitionProvider())),
                new ManagedFunctionRouteSelector(),
                routeSource(properties, clock),
                List.of(new DemoEchoLocalExecutor()),
                List.of(new DirectHttpRemoteFunctionInvoker(
                        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                        codec,
                        ignoredEndpoint -> { }
                )),
                codec,
                clock,
                null
        );
    }

    private static ManagedFunctionRouteSource routeSource(
            ManagedFunctionProperties properties,
            Clock clock
    ) {
        long appId = new AppContext(1L, "app-one", "App One", 0L).appId();
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                appId,
                "demo.echo",
                "v1",
                clock.instant(),
                0,
                properties.targetSnapshots("demo.echo")), null);
        return new RepositoryManagedFunctionRouteSource(repository);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void invokesDemoEchoOverDirectHttp() {
        ManagedFunctionInvokeResult result = service.invoke(new ManagedFunctionInvokeCommand(
                "demo.echo",
                InvocationMode.SYNC,
                Map.of("message", "hello-remote"),
                "inv-remote-00000001",
                "42",
                "1",
                "1",
                "trace-1"
        ));

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("message", "hello-remote");
        assertThat(result.runtimeRequestId()).isEqualTo("runtime-http-1");
    }
}
