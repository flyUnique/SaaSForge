package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;
import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.earlier;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration.PURPOSE;

@Component
final class ManagedNativeOcrCredentials implements OcrNativeCredentials, ScopedCredentialConsumerPort {
    private final NativeOcrProviderRegistrations registrations;
    private final HttpProviderExecutions executions;
    private final NativeOcrDispatchJournal journal;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialAccessService> access;
    private final CredentialAdoptionReadiness readiness;
    private final Clock clock;
    private final ObjectProvider<FileParseDebugRepository> debugOcr;
    private final TransactionTemplate transactions;
    private final ObjectProvider<OcrNativeRecognitionRepository> nativeRecognitions;
    private final NativeOcrWorkerLease workerLease;

    ManagedNativeOcrCredentials(NativeOcrProviderRegistrations registrations, HttpProviderExecutions executions,
            NativeOcrDispatchJournal journal, CredentialBindingRepository bindings, ObjectProvider<CredentialAccessService> access,
            CredentialAdoptionReadiness readiness, Clock clock, PlatformTransactionManager transactionManager,
            ObjectProvider<FileParseDebugRepository> debugOcr, ObjectProvider<OcrNativeRecognitionRepository> nativeRecognitions,
            NativeOcrWorkerLease workerLease) {
        this.registrations = registrations;
        this.executions = executions;
        this.journal = journal;
        this.bindings = bindings;
        this.access = access;
        this.readiness = readiness;
        this.clock = clock;
        this.debugOcr = debugOcr;
        this.nativeRecognitions = nativeRecognitions;
        this.workerLease = workerLease;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private static final class Proof implements CredentialExecution.AppProof {
        final Request request;
        final HttpProviderExecutions.Identity identity;
        final NativeOcrProviderRegistrations.Selected selected;
        volatile HttpProviderExecutions.NativeOcrLocked owned;
        volatile Long dispatchId;
        volatile Instant materialDeadline;

        Proof(Request request, HttpProviderExecutions.Identity identity, NativeOcrProviderRegistrations.Selected selected) {
            this.request = request;
            this.identity = identity;
            this.selected = selected;
        }
    }

    @Override public String consumerType() { return NativeOcrProviderRegistration.TYPE; }

    @Override public void requireTarget(Target target) {
        try {
            var selected = requireSelected(target, false);
            binding(selected);
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public BindingIdentity bindingIdentity(Target target) {
        var selected = requireSelected(target, false);
        return bindingIdentity(selected, binding(selected));
    }

    private static BindingIdentity bindingIdentity(NativeOcrProviderRegistrations.Selected selected, CredentialBinding binding) {
        var selection = selected.registration().target().selection();
        return new BindingIdentity(selection.id(), selection.revision(), binding.id(), binding.bindingGeneration());
    }

    @Override public void requireLegacyTargetAllowed(CloudVendor vendor) {
        if (NativeOcrManagement.runtimeReady(readiness, vendor) && registrations.adopted(vendor)) throw new Denied();
    }

    @Override public void pinAcceptedJob(Target target, AcceptedJob job) {
        try {
            var selected = requireSelected(target, true);
            registrations.requireGrant(target.selection(), job.tenantId(), job.sourceAppId());
            journal.pinAcceptedJob(job, selected.registration(), binding(selected));
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public Optional<OcrProviderResult> recover(Recovery request) {
        workerLease.retain(request.owner());
        try {
            return transactions.execute(status -> {
                var owned = executions.lockNativeSdkOcrRecovery(request);
                return journal.recovered(request, owned);
            });
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public void publishAcceptedJob(Recovery request, Runnable publish) {
        if (!(request.owner() instanceof OcrAsyncJobHandler.Attempt)) throw new Denied();
        try {
            transactions.executeWithoutResult(status -> {
                var owned = executions.lockNativeSdkOcrRecovery(request);
                publish.run();
                journal.settle(request, owned, owned.ownerId());
            });
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public void settleArtifact(Recovery request, Long artifactId) {
        if (!(request.owner() instanceof FileParseNativeOcrRecoveryAttempt)) throw new Denied();
        workerLease.retain(request.owner());
        try {
            transactions.executeWithoutResult(status ->
                    journal.settle(request, executions.lockNativeSdkOcrRecovery(request), artifactId));
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public <T> T use(Request request, Function<Lease, T> action) {
        workerLease.retain(request.owner());
        try {
            var selected = requireSelected(request.target(), false);
            registrations.requireGrant(request.target().selection(), request.owner().tenantId(), request.owner().sourceAppId());
            var binding = binding(selected);
            if (request.bindingIdentity() != null && !request.bindingIdentity().equals(bindingIdentity(selected, binding))) throw denied();
            var registration = selected.registration();
            var identity = executions.identifyNativeSdkOcr(request);
            var proof = new Proof(request, identity, selected);
            var context = executions.nativeSdkOcrContext(request, identity);
            var execution = new CredentialExecution.App(context, identity.reference(), proof);
            var deadline = earlier(request.owner().deadline(), clock.instant().plus(request.timeout()));
            var use = new CredentialUseContext(binding.scope(), binding.consumerScope(), registration.consumer(), PURPOSE,
                    registration.policy(), deadline, execution, binding.bindingGeneration());
            return access.getObject().withMaterial(use, binding.id(), (material, permit) -> {
                if (!(material instanceof CloudAccessKey key) || key.vendor() != request.target().vendor()) throw denied();
                return action.apply(new Lease() {
                    @Override public CloudAccessKey material() { return key; }
                    @Override public BindingIdentity bindingIdentity() {
                        return ManagedNativeOcrCredentials.bindingIdentity(selected, binding);
                    }
                    @Override public Instant deadline() { return permit.expiresAt(); }
                    @Override public void dispatch(URI endpoint) {
                        if (!request.target().origin().toString().equals(HttpsOrigins.canonical(endpoint))) throw new Denied();
                        proof.materialDeadline = permit.expiresAt();
                        try { permit.consume(); } catch (ApplicationException rejected) { throw new Denied(); }
                    }
                    @Override public void returned(Outcome outcome) {
                        journal.confirm(proof.dispatchId, request, proof.owned, binding, outcome);
                    }
                    @Override public OcrProviderResult persistReturned(OcrProviderResult result) {
                        byte[] normalized = NativeOcrRecoveryResult.write(result);
                        OcrProviderResult durable = NativeOcrRecoveryResult.read(normalized);
                        transactions.executeWithoutResult(status -> {
                            if (request.owner() instanceof FileParseHttpProviderAttempt file && file.ocrIntent() != null) {
                                debugOcr.getObject().acknowledgeOcrCall(file.ocrIntent(), FileParseDebugOcrCall.Outcome.RETURNED, clock.instant());
                            }
                            if (request.owner() instanceof NativeOcrRecognitionService.Attempt nativeOwner) {
                                nativeRecognitions.getObject().returned(nativeOwner.fact(), durable);
                                journal.confirm(proof.dispatchId, request, proof.owned, binding, new Outcome(null, false));
                            } else {
                                journal.confirmResult(proof.dispatchId, request, proof.owned, binding, normalized);
                            }
                        });
                        return durable;
                    }
                });
            });
        } catch (ApplicationException rejected) { throw new Denied(); }
    }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        if (!NativeOcrManagement.GLOBAL.equals(command.scope()) || !command.scope().equals(command.consumerScope())
                || !consumerType().equals(command.consumer().type()) || !PURPOSE.equals(command.purpose())
                || command.consumerPolicy() == null || command.fixedMaterialVersion() == null) throw denied();
        var key = new Selection(command.consumer().id(), command.consumerPolicy().revision());
        var revision = registrations.find(key, true, false).orElseThrow(HttpProviderExecutions::denied);
        var registration = revision.selected().registration();
        if (!revision.operator() || revision.state() != NativeOcrProviderRegistrations.State.STAGED
                || revision.selected().bindingId() != null || command.scheme() != registration.scheme()
                || !registration.policy().equals(command.consumerPolicy())) throw denied();
        return registration.policy();
    }

    @Override public void lockForUnbinding(SecurityContext context, CredentialBinding binding) { throw denied(); }

    @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.identity.reference().equals(execution.reference())
                || !proof.request.owner().tenantId().equals(execution.tenantId())
                || !proof.request.owner().sourceAppId().equals(execution.sourceAppId())) throw denied();
        var owned = executions.lockNativeSdkOcr(proof.request);
        if (!owned.identity().equals(proof.identity)) throw denied();
        var selected = requireSelected(proof.request.target(), true);
        registrations.requireGrant(proof.request.target().selection(), execution.tenantId(), execution.sourceAppId());
        if (!selected.equals(proof.selected) || !selected.bindingId().equals(binding.id())
                || !selected.registration().matches(binding) || !PURPOSE.equals(context.purpose())) throw denied();
        journal.requirePinned(proof.request.owner(), owned, selected.registration(), binding);
        journal.requireAvailable(proof.request, owned);
        proof.owned = owned;
        return new AppAdmission(selected.registration().policy(), owned.deadline());
    }

    @Override public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || proof.owned == null || proof.materialDeadline == null
                || proof.dispatchId != null) throw denied();
        proof.dispatchId = journal.begin(proof.request, proof.owned, binding, earlier(proof.materialDeadline, proof.owned.deadline()));
    }

    private NativeOcrProviderRegistrations.Selected requireSelected(Target target, boolean lock) {
        if (!NativeOcrManagement.runtimeReady(readiness, target.vendor())) throw denied();
        return registrations.require(target, lock);
    }

    private CredentialBinding binding(NativeOcrProviderRegistrations.Selected selected) {
        var registration = selected.registration();
        return bindings.find(registration.scope(), selected.bindingId()).filter(registration::matches)
                .orElseThrow(HttpProviderExecutions::denied);
    }
}
