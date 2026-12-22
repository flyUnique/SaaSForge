package io.saasforge.messaging.rabbitmq;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import tools.jackson.databind.json.JsonMapper;

/** AMQP has no read-only binding lookup. Use the explicit management endpoint without mutating topology. */
final class RabbitTopologyVerifier {
    void verify(ConnectionAccess access, ResolvedSubscription subscription) {
        access.requireSubscription(subscription);
        var settings = (RabbitConnectionSettings) access.settings();
        settings.requireSubscriptionVerification();
        access.withManagementMaterial(credentials -> {
            verify(settings, credentials, subscription);
            return null;
        });
    }

    void verify(RabbitConnectionSettings settings, BrokerCredentials credentials, ResolvedSubscription subscription) {
        settings.requireSubscriptionVerification();
        if (credentials.kind() != MessagingCredentialKind.USERNAME_PASSWORD || credentials.principal().contains(":")) {
            throw new IllegalArgumentException("RabbitMQ management Basic credentials invalid");
        }
        String exchange = subscription.target().channel().destination().require("exchange");
        String queue = subscription.revision().physicalQueue();
        String path = "/api/bindings/" + segment(settings.virtualHost()) + "/e/" + segment(exchange) + "/q/" + segment(queue);
        try (var client = HttpClient.newBuilder().connectTimeout(settings.timeout()).followRedirects(HttpClient.Redirect.NEVER).build()) {
            var request = HttpRequest.newBuilder(URI.create(settings.managementEndpoint() + path)).timeout(settings.timeout())
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((credentials.principal() + ":" + credentials.secret()).getBytes(StandardCharsets.UTF_8)))
                    .header("Accept", "application/json").GET().build();
            var pending = client.sendAsync(request, io.saasforge.common.http.BoundedHttpResponseBodies.bytes(1_048_576));
            try {
                var response = pending.get(settings.timeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
                if (response.statusCode() != 200) throw new IllegalArgumentException("RabbitMQ Binding lookup failed");
                byte[] bytes = response.body();
                var bindings = JsonMapper.builder().build().readTree(bytes);
                if (!bindings.isArray()) throw new IllegalArgumentException("invalid RabbitMQ Binding response");
                for (var binding : bindings) {
                    if (exchange.equals(binding.path("source").asText()) && queue.equals(binding.path("destination").asText())
                            && "queue".equals(binding.path("destination_type").asText())
                            && subscription.revision().settings().bindingKey().equals(binding.path("routing_key").asText())) return;
                }
                throw new IllegalArgumentException("RabbitMQ expected Binding is absent");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new IllegalStateException("RabbitMQ Binding lookup interrupted");
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
                throw new IllegalStateException("RabbitMQ Binding lookup failed");
            } finally { pending.cancel(true); client.shutdownNow(); }
        }
    }
    private static String segment(String value) {
        if (".".equals(value) || "..".equals(value)) return value.replace(".", "%2E");
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
