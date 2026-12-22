package io.saasforge.managedfunction.adapter.session.aliyun;

import com.aliyun.fc20230330.Client;
import com.aliyun.fc20230330.models.CreateSessionRequest;
import com.aliyun.fc20230330.models.CreateSessionResponse;
import com.aliyun.fc20230330.models.DeleteSessionRequest;
import com.aliyun.fc20230330.models.DeleteSessionResponse;
import com.aliyun.fc20230330.models.GetSessionRequest;
import com.aliyun.fc20230330.models.GetSessionResponse;
import com.aliyun.fc20230330.models.ListSessionsRequest;
import com.aliyun.fc20230330.models.ListSessionsResponse;
import com.aliyun.fc20230330.models.PauseSessionRequest;
import com.aliyun.fc20230330.models.PauseSessionResponse;
import com.aliyun.fc20230330.models.ResumeSessionRequest;
import com.aliyun.fc20230330.models.ResumeSessionResponse;
import com.aliyun.fc20230330.models.UpdateSessionRequest;
import com.aliyun.fc20230330.models.UpdateSessionResponse;
import com.aliyun.teaopenapi.models.Config;
import com.aliyun.teautil.models.RuntimeOptions;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentialResolver;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentials;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority.Action;
import okhttp3.OkHttpClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

public final class ResolvedAliyunFcSessionApiFactory implements AliyunFcSessionApiFactory {

    private final ManagedFunctionControlPlaneCredentialResolver credentialResolver;

    private final Clock clock;
    private final OkHttpClient transport;

    public ResolvedAliyunFcSessionApiFactory(ManagedFunctionControlPlaneCredentialResolver credentialResolver) {
        this(credentialResolver, Clock.systemUTC(), new OkHttpClient());
    }

    ResolvedAliyunFcSessionApiFactory(ManagedFunctionControlPlaneCredentialResolver credentialResolver, Clock clock,
            OkHttpClient transport) {
        this.credentialResolver = Objects.requireNonNull(credentialResolver, "credentialResolver must not be null");
        this.clock = Objects.requireNonNull(clock);
        this.transport = transport;
    }

    @Override
    public AliyunFcSessionApi open(
            ManagedFunctionControlPlaneProfile profile,
            ManagedFunctionTargetSnapshot target
    ) throws Exception {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(target, "target must not be null");
        profile.requireMatches(target);
        try (ManagedFunctionControlPlaneCredentials credentials =
                     credentialResolver.resolve(profile.credentialReference())) {
            if (!profile.allowsAccount(credentials.accountId())) {
                throw new IllegalArgumentException("resolved control-plane account is not allowed by the profile");
            }
            return new SdkAliyunFcSessionApi(config(credentials, target), null, target, null, null, null);
        }
    }

    @Override
    public AliyunFcSessionApi open(ManagedFunctionControlPlaneProfile profile, ManagedFunctionTargetSnapshot target,
            ManagedFunctionSessionAuthority authority, Instant deadline) throws Exception {
        if (authority == null) return open(profile, target);
        profile.requireMatches(target);
        if (!profile.equals(authority.profile()) || !profile.allowsAccount(authority.accountId())
                || !authority.accountId().matches("[0-9]{1,32}") || !target.region().matches("[a-z0-9-]{1,64}")
                || !target.functionName().matches("[A-Za-z0-9_-]{1,128}")) {
            throw new IllegalArgumentException("Alibaba FC control target is not authorized");
        }
        return new SdkAliyunFcSessionApi(null, authority, target, deadline, clock, transport);
    }

    private static Client config(ManagedFunctionControlPlaneCredentials credentials, ManagedFunctionTargetSnapshot target)
            throws Exception {
        char[] accessKeyId = credentials.copyAccessKeyId();
        char[] accessKeySecret = credentials.copyAccessKeySecret();
        char[] securityToken = credentials.copySecurityToken();
        try {
            var config = new Config().setAccessKeyId(new String(accessKeyId)).setAccessKeySecret(new String(accessKeySecret))
                    .setRegionId(target.region()).setEndpoint(endpoint(credentials.accountId(), target.region()))
                    .setProtocol("https").setEnableUsageDataCollection(false);
            if (securityToken != null) config.setSecurityToken(new String(securityToken));
            return new Client(config);
        } finally {
            Arrays.fill(accessKeyId, '\0');
            Arrays.fill(accessKeySecret, '\0');
            if (securityToken != null) Arrays.fill(securityToken, '\0');
        }
    }

    private static String endpoint(String account, String region) {
        return account + ".fcv3." + region + ".aliyuncs.com";
    }

    private static final class SdkAliyunFcSessionApi implements AliyunFcSessionApi {
        private final Client client;

        private final ManagedFunctionSessionAuthority authority;
        private final ManagedFunctionTargetSnapshot target;
        private final Instant deadline;
        private final Clock clock;
        private final OkHttpClient transport;

        private SdkAliyunFcSessionApi(Client client, ManagedFunctionSessionAuthority authority,
                ManagedFunctionTargetSnapshot target, Instant deadline, Clock clock, OkHttpClient transport) {
            this.client = client;
            this.authority = authority;
            this.target = target;
            this.deadline = deadline;
            this.clock = clock;
            this.transport = transport;
        }

        private <T> T call(Action action, String function, String qualifier, String sessionId,
                RuntimeOptions options, SdkAction<T> sdk) throws Exception {
            if (authority == null) return sdk.call(client);
            if (!target.functionName().equals(function) || !Objects.equals(target.qualifier(), qualifier)
                    || sessionId != null && !sessionId.matches("[A-Za-z0-9_-]{1,256}")) {
                throw new IllegalArgumentException("Alibaba FC request does not match the authorized selector");
            }
            return authority.use(action, target, sessionId, (keys, expiresAt, dispatch) -> {
                if (!authority.accountId().equals(keys.accountId())) throw new IllegalArgumentException("Alibaba FC account mismatch");
                var cutoff = expiresAt.isBefore(deadline) ? expiresAt : deadline;
                long remaining = Duration.between(clock.instant(), cutoff).toMillis();
                if (remaining <= 0) throw new IllegalArgumentException("Alibaba FC control authorization has expired");
                long timeout = Math.min(remaining, Math.min(options.connectTimeout, options.readTimeout));
                Client sdkClient;
                try {
                    sdkClient = config(keys, target);
                } catch (Exception invalid) {
                    throw new IllegalArgumentException("Alibaba FC SDK credential setup failed");
                }
                var guarded = new AliyunFcSessionWire(options, transport, clock, cutoff, timeout,
                        endpoint(keys.accountId(), target.region()), target, action, sessionId, keys, dispatch);
                try {
                    return sdk.call(sdkClient);
                } catch (Exception failure) {
                    throw guarded.safeFailure(failure);
                } finally {
                    guarded.close();
                }
            });
        }

        @FunctionalInterface
        private interface SdkAction<T> {
            T call(Client client) throws Exception;
        }

        @Override
        public CreateSessionResponse createSession(
                String functionName,
                CreateSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.CREATE, functionName, request.getQualifier(), request.getBody().getSessionId(), runtimeOptions,
                    sdk -> sdk.createSessionWithOptions(functionName, request, Map.of(), runtimeOptions));
        }

        @Override
        public GetSessionResponse getSession(
                String functionName,
                String sessionId,
                GetSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.INSPECT, functionName, request.getQualifier(), sessionId, runtimeOptions,
                    sdk -> sdk.getSessionWithOptions(functionName, sessionId, request, Map.of(), runtimeOptions));
        }

        @Override
        public ListSessionsResponse listSessions(
                String functionName,
                ListSessionsRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.LIST, functionName, request.getQualifier(), request.getSessionId(), runtimeOptions,
                    sdk -> sdk.listSessionsWithOptions(functionName, request, Map.of(), runtimeOptions));
        }

        @Override
        public UpdateSessionResponse updateSession(
                String functionName,
                String sessionId,
                UpdateSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.RENEW, functionName, request.getQualifier(), sessionId, runtimeOptions,
                    sdk -> sdk.updateSessionWithOptions(functionName, sessionId, request, Map.of(), runtimeOptions));
        }

        @Override
        public PauseSessionResponse pauseSession(
                String functionName,
                String sessionId,
                PauseSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.PAUSE, functionName, request.getQualifier(), sessionId, runtimeOptions,
                    sdk -> sdk.pauseSessionWithOptions(functionName, sessionId, request, Map.of(), runtimeOptions));
        }

        @Override
        public ResumeSessionResponse resumeSession(
                String functionName,
                String sessionId,
                ResumeSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.RESUME, functionName, request.getQualifier(), sessionId, runtimeOptions,
                    sdk -> sdk.resumeSessionWithOptions(functionName, sessionId, request, Map.of(), runtimeOptions));
        }

        @Override
        public DeleteSessionResponse deleteSession(
                String functionName,
                String sessionId,
                DeleteSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            return call(Action.TERMINATE, functionName, request.getQualifier(), sessionId, runtimeOptions,
                    sdk -> sdk.deleteSessionWithOptions(functionName, sessionId, request, Map.of(), runtimeOptions));
        }
    }
}
