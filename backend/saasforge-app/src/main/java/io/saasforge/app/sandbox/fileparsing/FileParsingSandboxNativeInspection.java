package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.util.Objects;

/** Source reconstruction uses only actual owned facts; it never dispatches or revives the original caller. */
public final class FileParsingSandboxNativeInspection implements FileParseOwnedNativeInspection {
    private final SandboxNativeExecutionRepository repository;
    private final FileParseToolEnvelopeCodec codec;
    private final FileParseResourceAdmission resources;
    private final FileParsingSandboxToolSource sources;

    public FileParsingSandboxNativeInspection(SandboxNativeExecutionRepository repository, FileParseToolEnvelopeCodec codec,
            FileParseResourceAdmission resources) {
        this.repository = Objects.requireNonNull(repository);
        this.codec = Objects.requireNonNull(codec);
        this.resources = Objects.requireNonNull(resources);
        this.sources = new FileParsingSandboxToolSource(repository, codec);
    }

    @Override
    public String nativeKind() {
        return FileParsingSandboxToolSource.KIND;
    }

    @Override
    public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var scope = candidate.run().owner().scope();
        var reference = preparation.reference();
        if (!nativeKind().equals(reference.kind())) {
            return new NativeCallOutcome.Unknown(reference, "SANDBOX_NATIVE_SOURCE_UNAVAILABLE");
        }
        var found = repository.find(new SandboxRuntimeScope(scope.tenantId(), scope.sourceAppId()), reference.id());
        if (found.isEmpty()) {
            return new NativeCallOutcome.Unknown(reference, "SANDBOX_NATIVE_SOURCE_UNAVAILABLE");
        }
        var fact = found.orElseThrow();
        FileParsingSandboxToolSource.snapshot(fact).requireOriginal(candidate, preparation,
                fact.call().callIdentity(), fact.call().executionReference());
        return FileParsingSandboxToolExecutor.outcome(fact, sources.knownRaw(fact), reference, codec);
    }

    @Override
    public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var result = readOnly(candidate, preparation);
        if (!(result instanceof NativeCallOutcome.Unknown)) {
            var owner = candidate.run().owner();
            var scope = owner.scope();
            Long ownerId = owner instanceof FileParseFlowOwner.DebugOwner debug ? debug.runId()
                    : owner instanceof FileParseFlowOwner.StageOwner stage ? stage.requestId()
                    : ((FileParseFlowOwner.UnitOwner) owner).requestId();
            resources.confirmOwnedNativeOutcome(scope.tenantId(), scope.sourceAppId(), owner instanceof FileParseFlowOwner.DebugOwner
                    ? FileParseResourceContext.OwnerType.DEBUG_RUN : FileParseResourceContext.OwnerType.REQUEST,
                    ownerId, preparation.plan(), result);
        }
        return result;
    }
}
