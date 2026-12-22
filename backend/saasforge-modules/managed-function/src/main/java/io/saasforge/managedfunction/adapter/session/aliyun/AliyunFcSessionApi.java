package io.saasforge.managedfunction.adapter.session.aliyun;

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
import com.aliyun.teautil.models.RuntimeOptions;

public interface AliyunFcSessionApi extends AutoCloseable {

    CreateSessionResponse createSession(
            String functionName,
            CreateSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    GetSessionResponse getSession(
            String functionName,
            String sessionId,
            GetSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    ListSessionsResponse listSessions(
            String functionName,
            ListSessionsRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    UpdateSessionResponse updateSession(
            String functionName,
            String sessionId,
            UpdateSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    PauseSessionResponse pauseSession(
            String functionName,
            String sessionId,
            PauseSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    ResumeSessionResponse resumeSession(
            String functionName,
            String sessionId,
            ResumeSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    DeleteSessionResponse deleteSession(
            String functionName,
            String sessionId,
            DeleteSessionRequest request,
            RuntimeOptions runtimeOptions
    ) throws Exception;

    @Override
    default void close() {
    }
}
