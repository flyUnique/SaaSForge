package io.saasforge.fileparsing.adapter.delivery;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStateConflictException;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryJobPayload;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRegistry;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

/** HTTP acknowledgement changes only the delivery job. */
public final class FileParseHttpDeliveryJobHandler implements AsyncJobHandler, AsyncJobRetryGuard {
    private final FileParseDeliverySubscriptionRegistry registry;
    private final FileParseDeliveryCredentials credentials;
    private final BoundedPinnedHttpTransport transport;
    private final ApprovedAddresses network;
    private final FileParseDeliveryProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper;

    /** The approved-address policy is installed by the server, never selected by subscription input. */
    @FunctionalInterface
    public interface ApprovedAddresses {
        List<InetAddress> resolve(FileParseDeliverySubscription.Definition target, Duration timeout) throws Exception;
    }

    public static List<InetAddress> approvedAddresses(FileParseDeliverySubscription.Definition target,
            Duration timeout) throws Exception {
        var addresses = BoundedDnsLookup.resolve(target.endpoint().getHost(), timeout);
        if (addresses.isEmpty() || !addresses.stream().allMatch(target.allowLoopbackHttp()
                ? InetAddress::isLoopbackAddress : PublicNetworkAddress::isPublicAddress)) {
            throw new IllegalArgumentException("FILE_PARSE_DELIVERY_ADDRESS_DENIED");
        }
        return addresses;
    }

    public FileParseHttpDeliveryJobHandler(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryCredentials credentials, BoundedPinnedHttpTransport transport, ApprovedAddresses network,
            FileParseDeliveryProperties properties, Clock clock, ObjectMapper mapper) {
        this.registry = registry;
        this.credentials = credentials;
        this.transport = transport;
        this.network = network;
        this.properties = properties;
        this.clock = clock;
        this.mapper = mapper;
    }

    @Override public String jobType() { return FileParseDeliveryJobPayload.JOB_TYPE; }

    @Override public void requireRetryable(AsyncJob job) {
        if (!jobType().equals(job.jobType())) return;
        try {
            FileParseDeliveryJobPayload.fromJob(job, mapper);
        } catch (RuntimeException invalid) {
            throw AsyncJobStateConflictException.retry(job.jobId(), new IllegalStateException("FILE_PARSE_DELIVERY_MANAGED_JOB_REQUIRED"));
        }
    }

    @Override public AsyncJobResult handle(AsyncJob job) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_TRANSACTION_FORBIDDEN");
        }
        FileParseDeliveryJobPayload payload;
        try {
            payload = FileParseDeliveryJobPayload.fromJob(job, mapper);
        } catch (RuntimeException invalid) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_INVALID_JOB");
        }
        FileParseDeliverySubscription subscription;
        try {
            subscription = registry.find(job.sourceAppId(), job.tenantId(), payload.admission().subscriptionId()).orElse(null);
        } catch (RuntimeException unavailable) {
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_REGISTRY_UNAVAILABLE");
        }
        if (subscription == null || !subscription.definition().active()) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_SUBSCRIPTION_UNAVAILABLE");
        }
        if (!subscription.appId().equals(job.sourceAppId()) || !subscription.tenantId().equals(job.tenantId())
                || !subscription.code().equals(payload.subscriptionCode()) || !payload.admission().matches(subscription)
                || !subscription.definition().kinds().contains(FileParseCompletionFact.Kind.fromEventType(payload.eventType()))) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_SUBSCRIPTION_SCOPE_MISMATCH");
        }
        byte[] body = payload.canonicalBody().getBytes(StandardCharsets.UTF_8);
        if (body.length > properties.getMaxBodyBytes()) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_BODY_LIMIT");
        }
        return send(job, payload, subscription, body);
    }

    private AsyncJobResult send(AsyncJob job, FileParseDeliveryJobPayload payload,
            FileParseDeliverySubscription subscription, byte[] body) {
        var timeout = properties.getRequestTimeout();
        long started = System.nanoTime();
        List<InetAddress> addresses;
        try {
            addresses = network.resolve(subscription.definition(), timeout);
        } catch (TimeoutException expired) {
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_TIMEOUT");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_INTERRUPTED");
        } catch (IllegalArgumentException denied) {
            return AsyncJobResult.permanentFailure("FILE_PARSE_DELIVERY_ADDRESS_DENIED");
        } catch (Exception unavailable) {
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_IO_FAILED");
        }

        try (var lease = credentials.open(job, subscription, payload.admission())) {
            String timestamp = Long.toString(clock.instant().getEpochSecond());
            byte[] secret = lease.signingKey();
            String signature;
            try {
                if (secret == null || secret.length < FileParseDeliveryCredentials.MINIMUM_SIGNING_KEY_BYTES) {
                    return AsyncJobResult.failure("FILE_PARSE_DELIVERY_CREDENTIAL_UNAVAILABLE");
                }
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(secret, "HmacSHA256"));
                signature = "sha256=" + HexFormat.of().formatHex(mac.doFinal(
                        (timestamp + "." + payload.canonicalBody()).getBytes(StandardCharsets.UTF_8)));
            } finally {
                if (secret != null) Arrays.fill(secret, (byte) 0);
            }
            var remaining = timeout.minusNanos(System.nanoTime() - started);
            if (remaining.isZero() || remaining.isNegative()) return AsyncJobResult.failure("FILE_PARSE_DELIVERY_TIMEOUT");
            int status = transport.postForStatus(new BoundedPinnedHttpTransport.Request(subscription.definition().endpoint(),
                    addresses, Map.of("Content-Type", "application/json", "X-File-Parse-Event-Id", payload.eventId(),
                            "X-File-Parse-Timestamp", timestamp, "X-File-Parse-Signature", signature), body, remaining, 1),
                    lease::consumePermit);
            if (status >= 200 && status < 300) {
                return AsyncJobResult.success(Map.of("deliveryStatus", "ACKNOWLEDGED", "eventId", payload.eventId(),
                        "subscriptionCode", payload.subscriptionCode(), "httpStatus", status));
            }
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_HTTP_" + status);
        } catch (BoundedPinnedHttpTransport.Failure failure) {
            return AsyncJobResult.failure("HTTP_TIMEOUT".equals(failure.getMessage())
                    ? "FILE_PARSE_DELIVERY_TIMEOUT" : "FILE_PARSE_DELIVERY_IO_FAILED");
        } catch (GeneralSecurityException unavailable) {
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_SIGNING_FAILED");
        } catch (RuntimeException unavailable) {
            return AsyncJobResult.failure("FILE_PARSE_DELIVERY_CREDENTIAL_UNAVAILABLE");
        }
    }
}
