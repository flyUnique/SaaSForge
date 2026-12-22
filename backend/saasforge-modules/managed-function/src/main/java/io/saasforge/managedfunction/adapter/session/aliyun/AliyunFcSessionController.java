package io.saasforge.managedfunction.adapter.session.aliyun;

import com.aliyun.fc20230330.models.CreateSessionInput;
import com.aliyun.fc20230330.models.CreateSessionRequest;
import com.aliyun.fc20230330.models.CreateSessionResponse;
import com.aliyun.fc20230330.models.DeleteSessionRequest;
import com.aliyun.fc20230330.models.GetSessionRequest;
import com.aliyun.fc20230330.models.GetSessionResponse;
import com.aliyun.fc20230330.models.ListSessionsOutput;
import com.aliyun.fc20230330.models.ListSessionsRequest;
import com.aliyun.fc20230330.models.ListSessionsResponse;
import com.aliyun.fc20230330.models.PauseSessionRequest;
import com.aliyun.fc20230330.models.PauseSessionResponse;
import com.aliyun.fc20230330.models.ResumeSessionRequest;
import com.aliyun.fc20230330.models.ResumeSessionResponse;
import com.aliyun.fc20230330.models.Session;
import com.aliyun.fc20230330.models.UpdateSessionInput;
import com.aliyun.fc20230330.models.UpdateSessionRequest;
import com.aliyun.fc20230330.models.UpdateSessionResponse;
import com.aliyun.tea.TeaException;
import com.aliyun.teautil.models.RuntimeOptions;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCapabilities;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCommand;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControlException;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionSessionView;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class AliyunFcSessionController implements ManagedFunctionSessionController {

    private static final int LIST_LIMIT = 100;
    private final ManagedFunctionControlPlaneProfileResolver profileResolver;
    private final AliyunFcSessionApiFactory apiFactory;
    private final Clock clock;

    public AliyunFcSessionController(
            ManagedFunctionControlPlaneProfileResolver profileResolver,
            AliyunFcSessionApiFactory apiFactory,
            Clock clock
    ) {
        this.profileResolver = Objects.requireNonNull(profileResolver, "profileResolver must not be null");
        this.apiFactory = Objects.requireNonNull(apiFactory, "apiFactory must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ManagedFunctionPlatform platform() {
        return ManagedFunctionPlatform.ALIYUN_FC;
    }

    @Override
    public ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target) {
        return capabilities(target, null);
    }

    @Override
    public ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target, ManagedFunctionSessionAuthority authority) {
        ManagedFunctionControlPlaneProfile profile = requireProfile(target, authority);
        return new ManagedFunctionSessionCapabilities(
                true,
                true,
                profile.nativePauseResumeEnabled(),
                profile.preservesMemoryOnPause(),
                profile.dynamicWorkspaceMount(),
                profile.maximumSessionTtl(),
                profile.maximumPauseDuration()
        );
    }

    @Override
    public void checkConnection(ManagedFunctionTargetSnapshot target, Instant deadline) {
        checkConnection(target, deadline, null);
    }

    @Override
    public void checkConnection(ManagedFunctionTargetSnapshot target, Instant deadline, ManagedFunctionSessionAuthority authority) {
        ManagedFunctionControlPlaneProfile profile = requireProfile(target, authority);
        try (AliyunFcSessionApi api = apiFactory.open(profile, target, authority, deadline)) {
            ListSessionsResponse response = api.listSessions(target.functionName(),
                    new ListSessionsRequest().setQualifier(target.qualifier()).setLimit(1),
                    runtimeOptions(target, deadline));
            if (response == null || response.getBody() == null || response.getBody().getSessions() == null) {
                throw new IllegalStateException("control-plane probe returned an invalid response");
            }
        } catch (Exception exception) {
            throw classify("ALIYUN_FC_CONTROL_PLANE_PROBE_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView create(ManagedFunctionSessionCommand command) {
        ManagedFunctionControlPlaneProfile profile = requireCommand(command);
        Duration sessionTtl = positiveDuration(clock.instant(), command.desiredExpiresAt(), "session TTL");
        profile.validateLease(sessionTtl, command.idleTimeout());
        CreateSessionRequest request = new CreateSessionRequest()
                .setQualifier(command.target().qualifier())
                .setBody(new CreateSessionInput()
                        .setSessionId(command.providerSessionId())
                        .setSessionTTLInSeconds(sessionTtl.toSeconds())
                        .setSessionIdleTimeoutInSeconds(command.idleTimeout().toSeconds())
                        .setDisableSessionIdReuse(true)
                        .setEnableAutoPause(false)
                        .setEnableAutoResume(false));
        try {
            try (AliyunFcSessionApi api = apiFactory.open(profile, command.target(), command.authority(), command.deadline())) {
                CreateSessionResponse response = api.createSession(
                        command.target().functionName(), request, runtimeOptions(command.target(), command.deadline()));
                return map(response == null ? null : response.getBody(), headers(response), command.providerSessionId());
            }
        } catch (Exception exception) {
            if (isConflict(exception) || isUncertain(exception)) {
                return readBackOrUnknown(command, exception);
            }
            throw classify("ALIYUN_FC_SESSION_CREATE_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView inspect(ManagedFunctionSessionSelector selector) {
        ManagedFunctionControlPlaneProfile profile = requireSelector(selector, true);
        try (AliyunFcSessionApi api = apiFactory.open(profile, selector.target(), selector.authority(), selector.deadline())) {
            GetSessionResponse response = api.getSession(
                    selector.target().functionName(),
                    selector.requireProviderSessionId(),
                    new GetSessionRequest().setQualifier(selector.target().qualifier()),
                    runtimeOptions(selector.target(), selector.deadline()));
            return map(response == null ? null : response.getBody(), headers(response), selector.providerSessionId());
        } catch (Exception exception) {
            if (isNotFound(exception)) {
                return terminal(selector.providerSessionId(), ManagedFunctionSessionState.TERMINATED);
            }
            throw classify("ALIYUN_FC_SESSION_INSPECT_FAILED", exception);
        }
    }

    @Override
    public List<ManagedFunctionSessionView> list(ManagedFunctionSessionSelector selector) {
        ManagedFunctionControlPlaneProfile profile = requireSelector(selector, false);
        ListSessionsRequest request = new ListSessionsRequest()
                .setQualifier(selector.target().qualifier())
                .setSessionId(selector.providerSessionId())
                .setLimit(LIST_LIMIT);
        try (AliyunFcSessionApi api = apiFactory.open(profile, selector.target(), selector.authority(), selector.deadline())) {
            ListSessionsResponse response = api.listSessions(
                    selector.target().functionName(), request, runtimeOptions(selector.target(), selector.deadline()));
            ListSessionsOutput body = response == null ? null : response.getBody();
            if (body == null || body.getSessions() == null) {
                return List.of();
            }
            Map<String, String> headers = headers(response);
            return body.getSessions().stream()
                    .map(session -> map(session, headers, selector.providerSessionId()))
                    .toList();
        } catch (Exception exception) {
            throw classify("ALIYUN_FC_SESSION_LIST_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView updateLease(ManagedFunctionSessionCommand command) {
        ManagedFunctionControlPlaneProfile profile = requireCommand(command);
        ManagedFunctionSessionView current = inspect(selector(command));
        if (current.state() == ManagedFunctionSessionState.TERMINATED) {
            return current;
        }
        if (current.createdAt() == null) {
            throw new ManagedFunctionSessionControlException(
                    "ALIYUN_FC_SESSION_CREATED_TIME_MISSING", false, null);
        }
        Duration sessionTtl = positiveDuration(current.createdAt(), command.desiredExpiresAt(), "session TTL");
        profile.validateLease(sessionTtl, command.idleTimeout());
        UpdateSessionRequest request = new UpdateSessionRequest()
                .setQualifier(command.target().qualifier())
                .setBody(new UpdateSessionInput()
                        .setSessionTTLInSeconds(sessionTtl.toSeconds())
                        .setSessionIdleTimeoutInSeconds(command.idleTimeout().toSeconds())
                        .setDisableSessionIdReuse(true)
                        .setEnableAutoPause(false)
                        .setEnableAutoResume(false));
        try (AliyunFcSessionApi api = apiFactory.open(profile, command.target(), command.authority(), command.deadline())) {
            UpdateSessionResponse response = api.updateSession(
                    command.target().functionName(), command.providerSessionId(), request,
                    runtimeOptions(command.target(), command.deadline()));
            return map(response == null ? null : response.getBody(), headers(response), command.providerSessionId());
        } catch (Exception exception) {
            if (isUncertain(exception)) {
                return readBackOrUnknown(command, exception);
            }
            throw classify("ALIYUN_FC_SESSION_UPDATE_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView pause(ManagedFunctionSessionCommand command) {
        ManagedFunctionControlPlaneProfile profile = requireCommand(command);
        requireNativePause(profile);
        try (AliyunFcSessionApi api = apiFactory.open(profile, command.target(), command.authority(), command.deadline())) {
            PauseSessionResponse response = api.pauseSession(
                    command.target().functionName(), command.providerSessionId(),
                    new PauseSessionRequest().setQualifier(command.target().qualifier()),
                    runtimeOptions(command.target(), command.deadline()));
            return map(response == null ? null : response.getBody(), headers(response), command.providerSessionId());
        } catch (Exception exception) {
            if (isUncertain(exception)) {
                return readBackOrUnknown(command, exception);
            }
            throw classify("ALIYUN_FC_SESSION_PAUSE_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView resume(ManagedFunctionSessionCommand command) {
        ManagedFunctionControlPlaneProfile profile = requireCommand(command);
        requireNativePause(profile);
        try (AliyunFcSessionApi api = apiFactory.open(profile, command.target(), command.authority(), command.deadline())) {
            ResumeSessionResponse response = api.resumeSession(
                    command.target().functionName(), command.providerSessionId(),
                    new ResumeSessionRequest().setQualifier(command.target().qualifier()).setFileSystemOnly(false),
                    runtimeOptions(command.target(), command.deadline()));
            return map(response == null ? null : response.getBody(), headers(response), command.providerSessionId());
        } catch (Exception exception) {
            if (isUncertain(exception)) {
                return readBackOrUnknown(command, exception);
            }
            throw classify("ALIYUN_FC_SESSION_RESUME_FAILED", exception);
        }
    }

    @Override
    public ManagedFunctionSessionView terminate(ManagedFunctionSessionCommand command) {
        ManagedFunctionControlPlaneProfile profile = requireCommand(command);
        try (AliyunFcSessionApi api = apiFactory.open(profile, command.target(), command.authority(), command.deadline())) {
            api.deleteSession(
                    command.target().functionName(), command.providerSessionId(),
                    new DeleteSessionRequest().setQualifier(command.target().qualifier()),
                    runtimeOptions(command.target(), command.deadline()));
            return terminal(command.providerSessionId(), ManagedFunctionSessionState.TERMINATED);
        } catch (Exception exception) {
            if (isNotFound(exception)) {
                return terminal(command.providerSessionId(), ManagedFunctionSessionState.TERMINATED);
            }
            if (isUncertain(exception)) {
                ManagedFunctionSessionView readback = readBackOrUnknown(command, exception);
                return readback.state() == ManagedFunctionSessionState.TERMINATED
                        ? readback
                        : unknown(command.providerSessionId());
            }
            throw classify("ALIYUN_FC_SESSION_TERMINATE_FAILED", exception);
        }
    }

    private ManagedFunctionControlPlaneProfile requireCommand(ManagedFunctionSessionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        return requireProfile(command.target(), command.authority());
    }

    private ManagedFunctionControlPlaneProfile requireSelector(
            ManagedFunctionSessionSelector selector,
            boolean requireSessionId
    ) {
        Objects.requireNonNull(selector, "selector must not be null");
        if (requireSessionId) {
            selector.requireProviderSessionId();
        }
        return requireProfile(selector.target(), selector.authority());
    }

    private ManagedFunctionControlPlaneProfile requireProfile(ManagedFunctionTargetSnapshot target, ManagedFunctionSessionAuthority authority) {
        Objects.requireNonNull(target, "target must not be null");
        if (target.platform() != platform()
                || target.transport() != ManagedFunctionTransport.DIRECT_HTTP
                || target.invocationMode() != InvocationMode.SYNC
                || target.sessionRouting().type() == ManagedFunctionSessionRoutingType.NONE) {
            throw new IllegalArgumentException(
                    "Alibaba FC session target must use Direct HTTP sync header or cookie routing");
        }
        ManagedFunctionControlPlaneProfile profile = authority == null ? profileResolver.require(target) : authority.profile();
        profile.requireMatches(target);
        if (!profile.sessionIsolationEnabled()) {
            throw new IllegalArgumentException("Alibaba FC session isolation must be enabled");
        }
        return profile;
    }

    private static void requireNativePause(ManagedFunctionControlPlaneProfile profile) {
        if (!profile.nativePauseResumeEnabled()) {
            throw new IllegalStateException("Alibaba FC native pause/resume is disabled by the profile");
        }
    }

    private ManagedFunctionSessionView readBackOrUnknown(
            ManagedFunctionSessionCommand command,
            Exception original
    ) {
        try {
            return inspect(selector(command));
        } catch (RuntimeException readbackFailure) {
            original.addSuppressed(readbackFailure);
            return unknown(command.providerSessionId());
        }
    }

    private static ManagedFunctionSessionSelector selector(ManagedFunctionSessionCommand command) {
        return new ManagedFunctionSessionSelector(
                command.target(), command.bindingDigest(), command.providerSessionId(), command.deadline(),
                command.generation(), command.fencingToken(), command.authority());
    }

    private RuntimeOptions runtimeOptions(ManagedFunctionTargetSnapshot target, Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw new ManagedFunctionSessionControlException("ALIYUN_FC_SESSION_DEADLINE_EXCEEDED", true, null);
        }
        long timeoutMillis = Math.min(target.timeout().toMillis(), remaining.toMillis());
        int timeout = Math.toIntExact(Math.max(1, Math.min(timeoutMillis, Integer.MAX_VALUE)));
        return new RuntimeOptions()
                .setAutoretry(false)
                .setMaxAttempts(1)
                .setConnectTimeout(timeout)
                .setReadTimeout(timeout);
    }

    private static Duration positiveDuration(Instant start, Instant end, String field) {
        Duration duration = Duration.between(start, end);
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        if (duration.toSeconds() <= 0) {
            throw new IllegalArgumentException(field + " is below provider precision");
        }
        return duration;
    }

    private static ManagedFunctionSessionView map(
            Session session,
            Map<String, String> headers,
            String expectedSessionId
    ) {
        if (session == null || session.getSessionId() == null) {
            throw new ManagedFunctionSessionControlException("ALIYUN_FC_SESSION_RESPONSE_INVALID", false, null);
        }
        if (expectedSessionId != null && !expectedSessionId.equals(session.getSessionId())) {
            throw new ManagedFunctionSessionControlException("ALIYUN_FC_SESSION_ID_MISMATCH", false, null);
        }
        Instant createdAt = instant(session.getCreatedTime());
        Long ttlSeconds = session.getSessionTTLInSeconds();
        Instant expiresAt = createdAt == null || ttlSeconds == null ? null : createdAt.plusSeconds(ttlSeconds);
        Duration idleTimeout = session.getSessionIdleTimeoutInSeconds() == null
                ? null
                : Duration.ofSeconds(session.getSessionIdleTimeoutInSeconds());
        return new ManagedFunctionSessionView(
                session.getSessionId(),
                state(session.getSessionStatus()),
                createdAt,
                instant(session.getLastModifiedTime()),
                expiresAt,
                idleTimeout,
                session.getContainerId(),
                requestId(headers)
        );
    }

    private static ManagedFunctionSessionState state(String providerState) {
        if (providerState == null) {
            return ManagedFunctionSessionState.UNKNOWN;
        }
        return switch (providerState.toUpperCase(Locale.ROOT)) {
            case "CREATING", "INITIALIZING" -> ManagedFunctionSessionState.CREATING;
            case "ACTIVE", "RUNNING" -> ManagedFunctionSessionState.ACTIVE;
            case "IDLE" -> ManagedFunctionSessionState.IDLE;
            case "PAUSED" -> ManagedFunctionSessionState.PAUSED;
            case "TERMINATING", "DELETING" -> ManagedFunctionSessionState.TERMINATING;
            case "TERMINATED", "DELETED" -> ManagedFunctionSessionState.TERMINATED;
            case "EXPIRED" -> ManagedFunctionSessionState.EXPIRED;
            default -> ManagedFunctionSessionState.UNKNOWN;
        };
    }

    private static Instant instant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static String requestId(Map<String, String> headers) {
        if (headers == null) {
            return null;
        }
        return headers.entrySet().stream()
                .filter(entry -> "x-fc-request-id".equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private static Map<String, String> headers(CreateSessionResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> headers(GetSessionResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> headers(ListSessionsResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> headers(UpdateSessionResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> headers(PauseSessionResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> headers(ResumeSessionResponse response) {
        return response == null ? Map.of() : nullToEmpty(response.getHeaders());
    }

    private static Map<String, String> nullToEmpty(Map<String, String> headers) {
        return headers == null ? Map.of() : headers;
    }

    private static ManagedFunctionSessionView terminal(String sessionId, ManagedFunctionSessionState state) {
        return new ManagedFunctionSessionView(sessionId, state, null, null, null, null, null, null);
    }

    private static ManagedFunctionSessionView unknown(String sessionId) {
        return terminal(sessionId, ManagedFunctionSessionState.UNKNOWN);
    }

    private static boolean isNotFound(Throwable failure) {
        TeaException exception = teaException(failure);
        return exception != null && (Integer.valueOf(404).equals(exception.getStatusCode())
                || "SESSIONNOTFOUND".equalsIgnoreCase(exception.getCode()));
    }

    private static boolean isConflict(Throwable failure) {
        TeaException exception = teaException(failure);
        return exception != null && Integer.valueOf(409).equals(exception.getStatusCode());
    }

    private static boolean isUncertain(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
        }
        TeaException exception = teaException(failure);
        return exception != null && (Integer.valueOf(429).equals(exception.getStatusCode())
                || exception.getStatusCode() != null && exception.getStatusCode() >= 500);
    }

    private static TeaException teaException(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TeaException teaException) {
                return teaException;
            }
        }
        return null;
    }

    private static ManagedFunctionSessionControlException classify(String code, Exception failure) {
        return new ManagedFunctionSessionControlException(code, isUncertain(failure), failure);
    }
}
