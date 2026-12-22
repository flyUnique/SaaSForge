package io.saasforge.httpclient.core.service;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.httpclient.core.model.HttpCallbackPayload;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Transactional
public class HttpCallbackService {
    private final AsyncJobService jobs;
    private final HttpEndpointProfileRepository profiles;
    private final HttpCallbackExecutionContextResolver contexts;

    public HttpCallbackService(AsyncJobService jobs, HttpEndpointProfileRepository profiles, HttpCallbackExecutionContextResolver contexts) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.contexts = contexts;
    }

    public AsyncJob submit(SecurityContext context, HttpCallRequest request, String idempotencyKey) {
        var trusted = contexts.authorizeSubmission(context);
        if (trusted.authMethod() != AuthenticationMethod.BEARER || trusted.actor().actorType() != PrincipalType.SYS_USER
                || trusted.sessionId() == null || !trusted.appId().equals(context.appId()) || !trusted.tenantId().equals(context.tenantId())) {
            throw new IllegalArgumentException("HTTP_CALLBACK_CALLER_INVALID");
        }
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{7,127}")) {
            throw new IllegalArgumentException("HTTP_CALLBACK_IDEMPOTENCY_REQUIRED");
        }
        var payload = HttpCallbackPayload.encode(request, trusted.sessionId());
        var requester = new AsyncJobRequester(trusted.actor().actorType(), trusted.actor().actorId());
        String key = "http-callback:" + idempotencyKey;
        var existing = jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, trusted.tenantId(), trusted.appId(), key);
        if (existing.isPresent()) return matching(existing.orElseThrow(), request.profileId(), payload, requester);
        var profile = profiles.findById(trusted.appId(), trusted.tenantId(), request.profileId())
                .orElseThrow(() -> new IllegalArgumentException("HTTP_PROFILE_NOT_FOUND"));
        if (!profile.appId().equals(trusted.appId()) || !profile.tenantId().equals(trusted.tenantId())) {
            throw new IllegalArgumentException("HTTP_PROFILE_NOT_FOUND");
        }
        profile.validateTarget(request.path(), request.method(), request.headers());
        var job = jobs.submitOrGet(new SubmitAsyncJobCommand(trusted.tenantId(), trusted.appId(), HttpCallbackPayload.JOB_TYPE,
                HttpCallbackPayload.BIZ_TYPE, request.profileId().toString(), payload, 1, key,
                AsyncJobTriggerMode.THREAD, 0, profile.timeout().plusSeconds(60)), requester, trusted);
        return matching(job, request.profileId(), payload, requester);
    }

    private AsyncJob matching(AsyncJob job, Long profileId, java.util.Map<String,Object> payload, AsyncJobRequester requester) {
        if (!HttpCallbackPayload.JOB_TYPE.equals(job.jobType()) || !HttpCallbackPayload.BIZ_TYPE.equals(job.bizType())
                || !profileId.toString().equals(job.bizId()) || !payload.equals(job.payload()) || !Objects.equals(requester, job.requestedBy())) {
            throw new IllegalArgumentException("HTTP_CALLBACK_IDEMPOTENCY_CONFLICT");
        }
        return job;
    }
}
