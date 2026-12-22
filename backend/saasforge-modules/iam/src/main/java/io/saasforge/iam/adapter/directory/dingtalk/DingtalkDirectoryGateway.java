package io.saasforge.iam.adapter.directory.dingtalk;

import io.saasforge.iam.port.directory.DirectoryIntegrationException;

import io.saasforge.iam.core.directory.DirectoryPage;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class DingtalkDirectoryGateway implements UserDirectoryGateway {
    private final DingtalkDirectoryConnection connection;
    private final HttpClient client;
    private final DingtalkDirectoryRequestSigner signer;
    private final JsonMapper json = JsonContractSupport.strictMapper();

    public DingtalkDirectoryGateway(DingtalkDirectoryConnection connection, HttpClient client, Clock clock) {
        this.connection = Objects.requireNonNull(connection, "connection");
        this.client = Objects.requireNonNull(client, "client");
        if (client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("Directory requests must not forward signatures through redirects");
        }
        signer = new DingtalkDirectoryRequestSigner(connection.privateKeyBase64(), clock);
    }

    @Override
    public DirectoryPage fetchPage(DirectorySourceKey source, int pageNo, int pageSize) {
        if (!connection.key().equals(source) || pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Directory source or requested pagination is invalid");
        }
        String endpoint = connection.url().toASCIIString();
        String separator = connection.url().getRawQuery() == null ? "?" : "&";
        var uri = URI.create(endpoint + separator + "pageNo=" + pageNo + "&pageSize=" + pageSize);
        var signed = signer.sign();
        var request = HttpRequest.newBuilder(uri).timeout(connection.timeout())
                .header("Accept", "application/json")
                .header("timestamp", signed.timestamp()).header("sign", signed.signature())
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        var pending = client.sendAsync(request, BoundedHttpResponseBodies.bytes(connection.maxResponseBytes()));
        try {
            var response = pending.get(connection.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new DirectoryIntegrationException("DIRECTORY_HTTP_FAILED");
            }
            return parse(response.body(), pageNo, pageSize);
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new DirectoryIntegrationException("DIRECTORY_REQUEST_INTERRUPTED");
        } catch (TimeoutException exception) {
            pending.cancel(true);
            throw new DirectoryIntegrationException("DIRECTORY_REQUEST_TIMEOUT");
        } catch (ExecutionException exception) {
            pending.cancel(true);
            throw new DirectoryIntegrationException("DIRECTORY_TRANSPORT_FAILED");
        }
    }

    private DirectoryPage parse(byte[] payload, int expectedPage, int expectedSize) {
        try {
            JsonNode root = json.readTree(payload);
            if (number(root.get("code")) != 100) {
                throw new DirectoryIntegrationException("DIRECTORY_BUSINESS_FAILED");
            }
            JsonNode data = root.get("data");
            if (data == null || !data.isObject() || number(data.get("pageNum")) != expectedPage
                    || number(data.get("pageSize")) != expectedSize) {
                throw new IllegalArgumentException("Directory page does not match its request");
            }
            long total = number(data.get("total"));
            JsonNode list = data.get("list");
            if (list == null || !list.isArray() || list.size() > expectedSize) {
                throw new IllegalArgumentException("Directory page list is invalid");
            }
            var users = new ArrayList<DirectoryUserSnapshot>();
            var seen = new HashSet<String>();
            for (JsonNode item : list) {
                JsonNode uuid = item.get("uuid");
                if (uuid == null || !uuid.isIntegralNumber()) {
                    throw new IllegalArgumentException("Directory UUID must be an integer");
                }
                String externalUuid = uuid.bigIntegerValue().toString();
                long fired = number(item.get("isFired"));
                if (fired != 0 && fired != 1 || !seen.add(externalUuid)) {
                    throw new IllegalArgumentException("Directory identity or departure flag is invalid");
                }
                users.add(new DirectoryUserSnapshot(externalUuid, text(item, "userId"), text(item, "unionId"),
                        text(item, "name"), text(item, "mobile"), text(item, "email"), text(item, "updateTime"), fired == 1));
            }
            return new DirectoryPage(expectedPage, expectedSize, total, users);
        } catch (DirectoryIntegrationException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            // Parser errors can contain original personnel data. Keep the boundary error code only.
            throw new DirectoryIntegrationException("DIRECTORY_RESPONSE_INVALID");
        }
    }

    private static long number(JsonNode value) {
        if (value == null || !value.isIntegralNumber()) {
            throw new IllegalArgumentException("Directory numeric field is missing or invalid");
        }
        return value.bigIntegerValue().longValueExact();
    }

    private static String text(JsonNode item, String field) {
        JsonNode value = item.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Directory text field is invalid");
        }
        return value.textValue();
    }
}
