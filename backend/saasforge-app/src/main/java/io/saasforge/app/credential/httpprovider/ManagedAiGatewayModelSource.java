package io.saasforge.app.credential.httpprovider;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiEnvironmentGateway;
import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.application.AiModelCatalogException;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
final class ManagedAiGatewayModelSource implements AiGatewayModelSource {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_MODELS = 5000;
    private static final JsonMapper JSON = JsonContractSupport.strictMapper();

    record Attempt(Long id, SecurityContext context, Instant deadline) implements ProviderHttpCredentials.Attempt {
        @Override public Long sourceAppId() { return context.appId(); }
        @Override public Long tenantId() { return context.tenantId(); }
    }

    private final AiProperties properties;
    private final ProviderHttpCredentials credentials;
    private final CurrentCredentialUser users;
    private final Clock clock;

    ManagedAiGatewayModelSource(AiProperties properties, ManagedHttpProviderCredentials credentials,
            CurrentCredentialUser users, Clock clock) {
        this.properties = properties;
        this.credentials = credentials;
        this.users = users;
        this.clock = clock;
    }

    @Override
    public Catalog readCatalog(SecurityContext context) {
        var current = users.requireSession(context);
        AiModelCatalogApplicationService.requireGatewaySyncAccess(current);
        try {
            var gateway = properties.environmentGateway();
            var catalog = gateway == null ? readRegisteredCatalog(current) : readEnvironmentCatalog(gateway);
            AiModelCatalogApplicationService.requireGatewaySyncAccess(users.requireSession(current));
            return catalog;
        } catch (ProviderHttpCredentials.Denied | ProviderHttpCredentials.Echo | IllegalArgumentException | JacksonException rejected) {
            throw AiModelCatalogException.gatewayUnavailable();
        }
    }

    private Catalog readEnvironmentCatalog(OpenAiEnvironmentGateway gateway) {
        var endpoint = gateway.models();
        var ids = read(gateway.httpClient(), endpoint, gateway.lease(endpoint, TIMEOUT), clock.instant().plus(TIMEOUT));
        return new Catalog(AiProperties.gatewayModelCatalogKey(properties.getProvider(), endpoint), ids);
    }

    private Catalog readRegisteredCatalog(SecurityContext current) {
        var selection = properties.gatewayModelCatalogSelection();
        var route = selection.resolve(credentials);
        if (!route.owner().equals(MetadataOwner.global())) throw new ProviderHttpCredentials.Denied();
        var attempt = new Attempt(MybatisPlusIdGenerator.nextId(), current, clock.instant().plus(TIMEOUT));
        var request = new ProviderHttpCredentials.Request(route, attempt, ProviderHttpCredentials.Operation.AI_LIST_MODELS,
                null, "models", TIMEOUT);
        var modelIds = credentials.use(request, lease -> read(credentials.httpClient(), route.endpoint(), lease, attempt.deadline()));
        return new Catalog(AiProperties.gatewayModelCatalogKey(selection.code(), selection.endpoint()), modelIds);
    }

    private List<String> read(HttpClient client, URI endpoint, ProviderHttpCredentials.Lease lease, Instant deadline) {
        if (client.followRedirects() != HttpClient.Redirect.NEVER) throw AiModelCatalogException.gatewayUnavailable();
        var builder = HttpRequest.newBuilder(endpoint).GET().header("Accept", "application/json");
        String authorization = lease.dispatch(endpoint, Thread.currentThread()::isInterrupted);
        Duration remaining = Duration.between(clock.instant(), deadline);
        Duration leaseRemaining = lease.remaining();
        if (remaining.compareTo(leaseRemaining) > 0) remaining = leaseRemaining;
        if (remaining.isNegative() || remaining.isZero()) throw AiModelCatalogException.gatewayUnavailable();
        var pending = client.sendAsync(builder.timeout(remaining).header("Authorization", authorization).build(),
                BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
        try {
            var response = pending.get(remaining.toNanos(), TimeUnit.NANOSECONDS);
            lease.returned();
            if (response.statusCode() != 200) throw AiModelCatalogException.gatewayUnavailable();
            var body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();
            lease.requireNoEcho(body);
            var root = JSON.readTree(body);
            if (root == null || !root.isObject()) throw AiModelCatalogException.gatewayUnavailable();
            var models = root.path("data");
            if (!models.isArray() || models.size() > MAX_MODELS || root.path("has_more").asBoolean(false)) {
                throw AiModelCatalogException.gatewayUnavailable();
            }
            var ids = new ArrayList<String>(models.size());
            for (var model : models) {
                var id = model.path("id");
                if (!id.isTextual()) throw AiModelCatalogException.gatewayUnavailable();
                lease.requireNoEcho(id.textValue());
                ids.add(id.textValue());
            }
            return ids;
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw AiModelCatalogException.gatewayUnavailable();
        } catch (ExecutionException | TimeoutException | CharacterCodingException failed) {
            pending.cancel(true);
            throw AiModelCatalogException.gatewayUnavailable();
        }
    }
}
