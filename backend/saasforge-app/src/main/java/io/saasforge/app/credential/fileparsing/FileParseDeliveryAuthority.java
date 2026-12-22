package io.saasforge.app.credential.fileparsing;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryJobPayload;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryManagementAccess;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRepository;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.TYPE;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.owns;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.policy;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.scope;

public final class FileParseDeliveryAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    private final FileParseDeliverySubscriptionRepository subscriptions;
    private final AsyncJobRepository jobs;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final IamAppClientRepository appClients;
    private final CurrentCredentialUser users;
    private final AuthorizationPort authorization;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final FileParseDeliveryProperties properties;

    public FileParseDeliveryAuthority(FileParseDeliverySubscriptionRepository subscriptions, AsyncJobRepository jobs,
            AppContextResolver apps, IamTenantService tenants, IamAppClientRepository appClients,
            CurrentCredentialUser users, AuthorizationPort authorization, ObjectMapper mapper, Clock clock, FileParseDeliveryProperties properties) {
        this.subscriptions = subscriptions;
        this.jobs = jobs;
        this.apps = apps;
        this.tenants = tenants;
        this.appClients = appClients;
        this.users = users;
        this.authorization = authorization;
        this.mapper = mapper;
        this.clock = clock;
        this.properties = properties;
    }

    @Override public String consumerType() { return TYPE; }

    public SecurityContext require(SecurityContext original, String permission) {
        var current = users.require(original, permission);
        if (!allowed(current, permission, FileParseDeliveryManagementAccess.RESOURCE)) throw denied();
        return current;
    }

    boolean mayReadCredential(SecurityContext current) {
        return allowed(current, FileParseDeliveryManagementAccess.READ, FileParseDeliveryManagementAccess.RESOURCE)
                && allowed(current, "credential:record:read", "credential:record");
    }

    private boolean allowed(SecurityContext current, String permission, String resource) {
        return authorization.authorize(current, new AuthorizationRequest(permission, resource,
                DataScopeType.ALL, current.tenantId())).isAllowed();
    }

    @Override public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
        if (!new CredentialScope(context.appId(), context.tenantId()).equals(owner)) return false;
        try {
            require(context, FileParseDeliveryManagementAccess.READ);
            return subscriptions.find(owner.appId(), owner.tenantId(), consumerId).isPresent();
        } catch (ApplicationException unavailable) {
            if (unavailable.errorType() == ErrorType.FORBIDDEN || unavailable.errorType() == ErrorType.UNAUTHORIZED
                    || unavailable.errorType() == ErrorType.NOT_FOUND) return false;
            throw unavailable;
        }
    }

    boolean targetAllowed(FileParseDeliverySubscription subscription) {
        var target = subscription.definition();
        return !target.allowLoopbackHttp() || target.endpointDigest().equals(subscription.importedLoopbackEndpointDigest())
                || properties.getApprovedLoopbackEndpoints().stream().anyMatch(approved ->
                    subscription.appId().equals(approved.appId()) && subscription.tenantId().equals(approved.tenantId())
                            && target.endpoint().toASCIIString().equals(approved.endpoint().toASCIIString()));
    }

    void requireTargetAllowed(FileParseDeliverySubscription subscription) {
        if (!targetAllowed(subscription)) {
            throw new CredentialException(ErrorType.FORBIDDEN, "FILE_PARSE_DELIVERY_LOOPBACK_UNAPPROVED");
        }
    }

    @Override public void validateSigningMaterial(String purpose, CredentialAuthenticationScheme scheme,
            CredentialMaterialFacts material) {
        if (!PURPOSE.equals(purpose) || scheme != SCHEME) throw denied();
        if (material == null || material.symmetricSigningKeyBytes() == null) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "FILE_PARSE_DELIVERY_SIGNING_KEY_FACT_REQUIRED");
        }
        if (!usableSigningMaterial(material)) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "FILE_PARSE_DELIVERY_SIGNING_KEY_TOO_SHORT");
        }
    }

    static boolean usableSigningMaterial(CredentialMaterialFacts material) {
        return SCHEME.acceptsSigningAlgorithm(material.signingAlgorithm())
                && material.symmetricSigningKeyBytes() != null
                && material.symmetricSigningKeyBytes() >= FileParseDeliveryCredentials.MINIMUM_SIGNING_KEY_BYTES;
    }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext original, BindCredentialCommand command) {
        var context = require(original, FileParseDeliveryManagementAccess.WRITE);
        var owner = new CredentialScope(context.appId(), context.tenantId());
        if (!owner.equals(command.scope()) || !owner.equals(command.consumerScope()) || !TYPE.equals(command.consumer().type())
                || !PURPOSE.equals(command.purpose()) || command.scheme() != SCHEME || command.fixedMaterialVersion() != null) {
            throw denied();
        }
        var row = lock(owner, command.consumer().id());
        if (row.bindingId() != null) throw denied();
        requireTargetAllowed(row);
        return policy(row);
    }

    @Override public void lockForUnbinding(SecurityContext original, CredentialBinding binding) {
        var context = require(original, FileParseDeliveryManagementAccess.WRITE);
        var row = lock(new CredentialScope(context.appId(), context.tenantId()), binding.consumer().id());
        if (!owns(row, binding)) throw denied();
    }

    public CredentialUseContext context(AsyncJob expected, FileParseDeliverySubscription subscription,
            FileParseDeliveryJobPayload.Admission admitted) {
        var owner = scope(subscription);
        var current = jobs.findById(owner.tenantId(), owner.appId(), expected.jobId())
                .orElseThrow(FileParseDeliveryAuthority::denied);
        var payload = requireRunning(current, reference(expected));
        if (!current.payload().equals(expected.payload()) || !current.bizId().equals(expected.bizId())
                || !current.timeoutAt().equals(expected.timeoutAt()) || !payload.admission().equals(admitted)
                || !matches(subscription, payload)) throw denied();
        var security = SecurityContext.systemExecution(tenants.requireActiveTenantContext(current.tenantId()),
                apps.requireAppContext(current.sourceAppId()), current.traceId(), reference(current));
        return new CredentialUseContext(owner, owner, FileParseDeliveryCredentialPolicy.consumer(subscription), PURPOSE,
                policy(subscription), current.timeoutAt(), new CredentialExecution.App(security, reference(current)),
                admitted.bindingGeneration());
    }

    @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        var security = execution.securityContext();
        var owner = new CredentialScope(execution.sourceAppId(), execution.tenantId());
        if (security.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                || !execution.reference().equals(security.executionReference())
                || !owner.equals(context.scope()) || !owner.equals(context.consumerScope())
                || !TYPE.equals(context.consumer().type()) || !PURPOSE.equals(context.purpose())
                || !context.consumer().equals(binding.consumer())) throw denied();

        String[] parts = execution.reference().split(":", -1);
        if (parts.length != 4 || !"async-job".equals(parts[0]) || !"attempt".equals(parts[2])) throw denied();
        Long jobId = LongValueContract.positiveString(parts[1], "jobId");
        var job = jobs.findByIdForUpdate(owner.tenantId(), owner.appId(), jobId)
                .orElseThrow(FileParseDeliveryAuthority::denied);
        var payload = requireRunning(job, execution.reference());
        var row = lock(owner, context.consumer().id());
        var accepted = payload.admission();
        if (!context.deadline().equals(job.timeoutAt()) || !matches(row, payload) || !owns(row, binding)
                || !accepted.credentialId().equals(binding.credentialId())
                || accepted.credentialPolicyGeneration() != binding.policyGeneration()
                || accepted.bindingGeneration() != binding.bindingGeneration()
                || accepted.bindingGeneration() != context.bindingGeneration()) throw denied();
        tenants.requireActiveTenantContext(owner.tenantId());
        apps.requireAppContext(owner.appId());
        if (!appClients.isTenantAppActive(owner.tenantId(), owner.appId())) throw denied();
        requireTargetAllowed(row);
        return policy(row);
    }

    private FileParseDeliveryJobPayload requireRunning(AsyncJob job, String expectedReference) {
        if (job.executionScope() != ExecutionScope.APP || job.status() != AsyncJobStatus.RUNNING
                || job.attempts() <= 0 || !reference(job).equals(expectedReference)
                || job.triggerMode() != AsyncJobTriggerMode.SCHEDULED || !AsyncJobRequester.system().equals(job.requestedBy())
                || job.cancellationRequestedAt() != null || job.timeoutAt() == null || !clock.instant().isBefore(job.timeoutAt())) {
            throw denied();
        }
        try {
            return FileParseDeliveryJobPayload.fromJob(job, mapper);
        } catch (RuntimeException invalid) {
            throw denied();
        }
    }

    private FileParseDeliverySubscription lock(CredentialScope owner, Long id) {
        return subscriptions.lock(owner.appId(), owner.tenantId(), id).orElseThrow(FileParseDeliveryAuthority::denied);
    }

    private static boolean matches(FileParseDeliverySubscription subscription, FileParseDeliveryJobPayload payload) {
        return subscription.definition().active() && payload.subscriptionCode().equals(subscription.code())
                && payload.admission().matches(subscription)
                && subscription.definition().kinds().contains(FileParseCompletionFact.Kind.fromEventType(payload.eventType()));
    }

    private static String reference(AsyncJob job) {
        return "async-job:" + job.jobId() + ":attempt:" + job.attempts();
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "FILE_PARSE_DELIVERY_AUTHORITY_DENIED");
    }
}
