package io.saasforge.managedfunction.adapter.session.aliyun;

import com.aliyun.fc20230330.models.CreateSessionRequest;
import com.aliyun.fc20230330.models.CreateSessionResponse;
import com.aliyun.fc20230330.models.DeleteSessionRequest;
import com.aliyun.fc20230330.models.DeleteSessionResponse;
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
import com.aliyun.fc20230330.models.UpdateSessionRequest;
import com.aliyun.fc20230330.models.UpdateSessionResponse;
import com.aliyun.tea.TeaException;
import com.aliyun.teautil.models.RuntimeOptions;
import io.saasforge.managedfunction.application.ConfiguredManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCommand;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AliyunFcSessionControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-11T10:00:00Z");
    private static final String SESSION_ID = "sandbox_session_1";
    private final FakeAliyunFcSessionApi api = new FakeAliyunFcSessionApi();
    private AliyunFcSessionController controller;

    @BeforeEach
    void setUp() {
        ManagedFunctionControlPlaneProfile profile = new ManagedFunctionControlPlaneProfile(
                "aliyun-primary", ManagedFunctionPlatform.ALIYUN_FC, Set.of("123456789"),
                Set.of("cn-hongkong"), Set.of("sandbox"), Set.of("LATEST"),
                "secret://managed-function/aliyun-primary", Duration.ofHours(24), Duration.ofHours(1),
                Duration.ofHours(2), true, true, false, true);
        controller = new AliyunFcSessionController(
                new ConfiguredManagedFunctionControlPlaneProfileResolver(List.of(profile)),
                (resolvedProfile, target) -> api,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void connectivityProbeUsesReadOnlyBoundedListAndRejectsMalformedResponse() {
        controller.checkConnection(target(), NOW.plusSeconds(10));
        assertThat(api.listRequest.getLimit()).isEqualTo(1);
        assertThat(api.listRequest.getQualifier()).isEqualTo("LATEST");
        assertThat(api.listRequest.getSessionId()).isNull();
        assertThat(api.createRequest).isNull();
        api.invalidListResponse = true;
        assertThatThrownBy(() -> controller.checkConnection(target(), NOW.plusSeconds(10)))
                .isInstanceOf(io.saasforge.managedfunction.application.ManagedFunctionSessionControlException.class);
    }

    @Test
    void createUsesTypedSdkRequestAndMapsStableSessionState() {
        api.session = session("Active");

        var view = controller.create(command());

        assertThat(api.createFunctionName).isEqualTo("sandbox");
        assertThat(api.createRequest.getQualifier()).isEqualTo("LATEST");
        assertThat(api.createRequest.getBody().getSessionId()).isEqualTo(SESSION_ID);
        assertThat(api.createRequest.getBody().getSessionTTLInSeconds()).isEqualTo(20 * 60 * 60L);
        assertThat(api.createRequest.getBody().getSessionIdleTimeoutInSeconds()).isEqualTo(20 * 60L);
        assertThat(api.createRequest.getBody().getDisableSessionIdReuse()).isTrue();
        assertThat(view.providerSessionId()).isEqualTo(SESSION_ID);
        assertThat(view.physicalInstanceId()).isEqualTo("container-1");
        assertThat(view.state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
        assertThat(view.providerRequestId()).isEqualTo("req-1");
        assertThat(view.toString()).doesNotContain(SESSION_ID).doesNotContain("req-1");
    }

    @Test
    void lifecycleControlIsIndependentOfHeaderOrCookieDataPlaneRouting() {
        api.session = session("Active");
        ManagedFunctionSessionCommand command = new ManagedFunctionSessionCommand(
                cookieTarget(), "sha256:binding", SESSION_ID, 41L,
                "idem-cookie", "sha256:request", NOW.plusSeconds(30), 1, 7,
                NOW.plus(Duration.ofHours(20)), Duration.ofMinutes(20), "workspace-1");

        assertThat(controller.create(command).state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
    }

    @Test
    void inspectAndListUseExactFunctionQualifierAndOptionalSessionSelector() {
        api.session = session("Paused");

        assertThat(controller.inspect(selector()).state()).isEqualTo(ManagedFunctionSessionState.PAUSED);
        assertThat(api.getFunctionName).isEqualTo("sandbox");
        assertThat(api.getSessionId).isEqualTo(SESSION_ID);
        assertThat(api.getRequest.getQualifier()).isEqualTo("LATEST");

        assertThat(controller.list(selector())).singleElement()
                .extracting(view -> view.state())
                .isEqualTo(ManagedFunctionSessionState.PAUSED);
        assertThat(api.listRequest.getSessionId()).isEqualTo(SESSION_ID);
        assertThat(api.listRequest.getQualifier()).isEqualTo("LATEST");
    }

    @Test
    void updatePauseResumeAndDeleteUseTypedSdkMethods() {
        api.session = session("Active");

        controller.updateLease(command());
        assertThat(api.updateRequest.getBody().getSessionTTLInSeconds()).isEqualTo(20 * 60 * 60L);
        assertThat(api.updateRequest.getBody().getSessionIdleTimeoutInSeconds()).isEqualTo(20 * 60L);
        controller.pause(command());
        controller.resume(command());
        assertThat(controller.terminate(command()).state()).isEqualTo(ManagedFunctionSessionState.TERMINATED);

        assertThat(api.pauseRequest.getQualifier()).isEqualTo("LATEST");
        assertThat(api.resumeRequest.getQualifier()).isEqualTo("LATEST");
        assertThat(api.deleteRequest.getQualifier()).isEqualTo("LATEST");
    }

    @Test
    void deleteNotFoundIsIdempotentlyTerminated() {
        api.deleteFailure = teaFailure(404, "SessionNotFound");

        assertThat(controller.terminate(command()).state()).isEqualTo(ManagedFunctionSessionState.TERMINATED);
    }

    @Test
    void uncertainCreateReadsBackTheSameDeterministicSessionId() {
        api.createFailure = new java.net.http.HttpTimeoutException("secret-provider-message");
        api.session = session("Active");

        assertThat(controller.create(command()).state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
        assertThat(api.getSessionId).isEqualTo(SESSION_ID);
    }

    @Test
    void unknownProviderStatusNeverLeaksIntoTheCoreState() {
        api.session = session("FutureProviderState");

        assertThat(controller.inspect(selector()).state()).isEqualTo(ManagedFunctionSessionState.UNKNOWN);
    }

    private static ManagedFunctionSessionCommand command() {
        return new ManagedFunctionSessionCommand(target(), "sha256:binding", SESSION_ID, 41L,
                "idem-1", "sha256:request", NOW.plusSeconds(30), 1, 7,
                NOW.plus(Duration.ofHours(20)), Duration.ofMinutes(20), "workspace-1");
    }

    private static ManagedFunctionSessionSelector selector() {
        return new ManagedFunctionSessionSelector(target(), "sha256:binding", SESSION_ID,
                NOW.plusSeconds(30), 1, 7);
    }

    private static ManagedFunctionTargetSnapshot target() {
        return new ManagedFunctionTargetSnapshot(
                "aliyun", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 100, true, "aliyun-primary", "cn-hongkong", "sandbox", "LATEST",
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.header("x-affinity-header-v1"), Duration.ofSeconds(10), "v1");
    }

    private static ManagedFunctionTargetSnapshot cookieTarget() {
        return new ManagedFunctionTargetSnapshot(
                "aliyun", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 100, true, "aliyun-primary", "cn-hongkong", "sandbox", "LATEST",
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.cookie("fc-session"), Duration.ofSeconds(10), "v1");
    }

    private static Session session(String state) {
        return new Session()
                .setSessionId(SESSION_ID)
                .setFunctionName("sandbox")
                .setQualifier("LATEST")
                .setSessionStatus(state)
                .setContainerId("container-1")
                .setCreatedTime(NOW.toString())
                .setLastModifiedTime(NOW.plusSeconds(2).toString())
                .setSessionTTLInSeconds(20 * 60 * 60L)
                .setSessionIdleTimeoutInSeconds(20 * 60L);
    }

    private static TeaException teaFailure(int status, String code) {
        TeaException exception = new TeaException();
        exception.setStatusCode(status);
        exception.setCode(code);
        return exception;
    }

    private static final class FakeAliyunFcSessionApi implements AliyunFcSessionApi {
        private Session session;
        private Exception createFailure;
        private Exception deleteFailure;
        private String createFunctionName;
        private CreateSessionRequest createRequest;
        private String getFunctionName;
        private String getSessionId;
        private GetSessionRequest getRequest;
        private ListSessionsRequest listRequest;
        private boolean invalidListResponse;
        private UpdateSessionRequest updateRequest;
        private PauseSessionRequest pauseRequest;
        private ResumeSessionRequest resumeRequest;
        private DeleteSessionRequest deleteRequest;

        @Override
        public CreateSessionResponse createSession(
                String functionName,
                CreateSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            createFunctionName = functionName;
            createRequest = request;
            if (createFailure != null) {
                throw createFailure;
            }
            return new CreateSessionResponse().setStatusCode(200).setHeaders(Map.of("x-fc-request-id", "req-1"))
                    .setBody(session);
        }

        @Override
        public GetSessionResponse getSession(
                String functionName,
                String sessionId,
                GetSessionRequest request,
                RuntimeOptions runtimeOptions
        ) {
            getFunctionName = functionName;
            getSessionId = sessionId;
            getRequest = request;
            return new GetSessionResponse().setStatusCode(200).setHeaders(Map.of("x-fc-request-id", "req-2"))
                    .setBody(session);
        }

        @Override
        public ListSessionsResponse listSessions(
                String functionName,
                ListSessionsRequest request,
                RuntimeOptions runtimeOptions
        ) {
            listRequest = request;
            if (invalidListResponse) {
                return new ListSessionsResponse().setStatusCode(200);
            }
            return new ListSessionsResponse().setStatusCode(200)
                    .setBody(new ListSessionsOutput().setSessions(session == null ? List.of() : List.of(session)));
        }

        @Override
        public UpdateSessionResponse updateSession(
                String functionName,
                String sessionId,
                UpdateSessionRequest request,
                RuntimeOptions runtimeOptions
        ) {
            updateRequest = request;
            return new UpdateSessionResponse().setStatusCode(200).setBody(session);
        }

        @Override
        public PauseSessionResponse pauseSession(
                String functionName,
                String sessionId,
                PauseSessionRequest request,
                RuntimeOptions runtimeOptions
        ) {
            pauseRequest = request;
            return new PauseSessionResponse().setStatusCode(200).setBody(session("Paused"));
        }

        @Override
        public ResumeSessionResponse resumeSession(
                String functionName,
                String sessionId,
                ResumeSessionRequest request,
                RuntimeOptions runtimeOptions
        ) {
            resumeRequest = request;
            return new ResumeSessionResponse().setStatusCode(200).setBody(session("Active"));
        }

        @Override
        public DeleteSessionResponse deleteSession(
                String functionName,
                String sessionId,
                DeleteSessionRequest request,
                RuntimeOptions runtimeOptions
        ) throws Exception {
            deleteRequest = request;
            if (deleteFailure != null) {
                throw deleteFailure;
            }
            return new DeleteSessionResponse().setStatusCode(204);
        }
    }
}
