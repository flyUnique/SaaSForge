package io.saasforge.app.iam.config;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.core.directory.DirectoryPage;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.port.directory.DirectoryIntegrationException;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class WecomDirectoryGateway implements UserDirectoryGateway {
    private static final URI API = URI.create("https://qyapi.weixin.qq.com/cgi-bin");
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private final DirectorySourceKey key;
    private final String corpId;
    private final String secret;
    private final long departmentId;
    private final HttpClient client;
    private final Clock clock;
    private final JsonMapper json = JsonContractSupport.strictMapper();
    private final ConcurrentHashMap<String, CachedUsers> cache = new ConcurrentHashMap<>();

    public WecomDirectoryGateway(DirectorySourceKey key, String corpId, String secret, long departmentId,
            HttpClient client, Clock clock) {
        this.key = Objects.requireNonNull(key);
        this.corpId = Objects.requireNonNull(corpId);
        this.secret = Objects.requireNonNull(secret);
        this.departmentId = departmentId;
        this.client = Objects.requireNonNull(client);
        this.clock = Objects.requireNonNull(clock);
        if (client.followRedirects() != HttpClient.Redirect.NEVER || departmentId <= 0) {
            throw new IllegalArgumentException("Enterprise WeChat directory transport is invalid");
        }
    }

    @Override
    public DirectoryPage fetchPage(DirectorySourceKey source, int pageNo, int pageSize) {
        if (!key.equals(source) || pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Directory source or requested pagination is invalid");
        }
        var cached = cache.get(key.toString());
        if (cached == null || cached.loadedAt.plusSeconds(30).isBefore(clock.instant())) {
            cached = new CachedUsers(load(), clock.instant());
            cache.put(key.toString(), cached);
        }
        var users = cached.users;
        int from = Math.min((pageNo - 1) * pageSize, users.size());
        int to = Math.min(from + pageSize, users.size());
        return new DirectoryPage(pageNo, pageSize, users.size(), users.subList(from, to));
    }

    private java.util.List<DirectoryUserSnapshot> load() {
        String token = text(get(URI.create(API + "/gettoken?corpid=" + encoded(corpId)
                + "&corpsecret=" + encoded(secret))), "access_token");
        var root = get(URI.create(API + "/user/list?access_token=" + encoded(token)
                + "&department_id=" + departmentId + "&fetch_child=1"));
        var list = root.get("userlist");
        if (list == null || !list.isArray()) {
            throw new DirectoryIntegrationException("DIRECTORY_RESPONSE_INVALID");
        }
        var result = new ArrayList<DirectoryUserSnapshot>();
        var seen = new HashSet<String>();
        for (JsonNode item : list) {
            String userId = text(item, "userid");
            String name = text(item, "name");
            if (!seen.add(userId)) {
                throw new DirectoryIntegrationException("DIRECTORY_RESPONSE_INVALID");
            }
            result.add(new DirectoryUserSnapshot(userId, userId, textOrNull(item, "unionid"), name,
                    textOrNull(item, "mobile"), textOrNull(item, "email"), null,
                    numberOrDefault(item, "status", 1) != 1));
        }
        return java.util.List.copyOf(result);
    }

    private JsonNode get(URI uri) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json").GET().build();
            HttpResponse<byte[]> response = client.send(request, BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
            if (response.statusCode() != 200) {
                throw new DirectoryIntegrationException("DIRECTORY_HTTP_FAILED");
            }
            JsonNode root = json.readTree(response.body());
            if (root == null || !root.isObject() || numberOrDefault(root, "errcode", -1) != 0) {
                throw new DirectoryIntegrationException("DIRECTORY_BUSINESS_FAILED");
            }
            return root;
        } catch (DirectoryIntegrationException exception) {
            throw exception;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DirectoryIntegrationException("DIRECTORY_REQUEST_INTERRUPTED");
        } catch (Exception exception) {
            throw new DirectoryIntegrationException("DIRECTORY_RESPONSE_INVALID");
        }
    }

    private static String text(JsonNode object, String field) {
        String value = textOrNull(object, field);
        if (value == null || value.length() > 150) {
            throw new DirectoryIntegrationException("DIRECTORY_RESPONSE_INVALID");
        }
        return value;
    }

    private static String textOrNull(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || value.isNull() || !value.isTextual() || value.textValue().isBlank()
                || value.textValue().chars().anyMatch(Character::isISOControl)) {
            return null;
        }
        return value.textValue();
    }

    private static long numberOrDefault(JsonNode object, String field, long fallback) {
        JsonNode value = object.get(field);
        return value == null || !value.isIntegralNumber() || !value.canConvertToLong() ? fallback : value.longValue();
    }

    private static String encoded(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private record CachedUsers(java.util.List<DirectoryUserSnapshot> users, Instant loadedAt) {
    }
}
