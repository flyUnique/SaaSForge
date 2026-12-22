package io.saasforge.sandbox.application.execution;

import io.saasforge.file.application.FileStorageWriteUnknownException;
import io.saasforge.sandbox.application.file.ReadSandboxFileCommand;
import io.saasforge.sandbox.application.file.WriteSandboxFileCommand;
import io.saasforge.sandbox.application.file.DefaultSandboxFileTransferFacade;
import io.saasforge.sandbox.application.file.SandboxFileTransferFacade;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationFactory;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxProcessView;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactInputRequest;
import io.saasforge.sandbox.port.SandboxArtifactArchiveWitness;
import io.saasforge.sandbox.port.SandboxArtifactOutputRequest;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxArtifactSource;
import io.saasforge.sandbox.port.SandboxArtifactStagingRequest;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DefaultSandboxExecutionFacade implements SandboxExecutionFacade {

    private static final Logger log = LoggerFactory.getLogger(DefaultSandboxExecutionFacade.class);
    private static final int MAX_TRANSFER_BYTES = 64 * 1024 * 1024;
    private static final JsonMapper ARCHIVE_IDENTITY = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    private final SandboxGateway gateway;
    private final SandboxInstanceRepository instances;
    private final SandboxOperationRepository operations;
    private final SandboxProcessRepository processes;
    private final SandboxArtifactPort artifactPort;
    private final SandboxSystemActorPolicy systemActorPolicy;
    private final SandboxRuntimeProperties properties;
    private final Clock clock;
    private final SandboxFileTransferFacade fileTransfers;

    public DefaultSandboxExecutionFacade(
            SandboxGateway gateway,
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxProcessRepository processes,
            SandboxArtifactPort artifactPort,
            SandboxSystemActorPolicy systemActorPolicy,
            SandboxRuntimeProperties properties,
            Clock clock
    ) {
        this(gateway, instances, operations, processes, artifactPort, systemActorPolicy, properties, clock,
                new DefaultSandboxFileTransferFacade(gateway, instances, operations, properties, clock));
    }

    public DefaultSandboxExecutionFacade(
            SandboxGateway gateway, SandboxInstanceRepository instances, SandboxOperationRepository operations,
            SandboxProcessRepository processes, SandboxArtifactPort artifactPort,
            SandboxSystemActorPolicy systemActorPolicy, SandboxRuntimeProperties properties, Clock clock,
            SandboxFileTransferFacade fileTransfers
    ) {
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
        this.systemActorPolicy = Objects.requireNonNull(systemActorPolicy, "systemActorPolicy must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.fileTransfers = Objects.requireNonNull(fileTransfers, "fileTransfers must not be null");
    }

    @Override
    public SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command) {
        return execute(command,null,null);
    }

    @Override public boolean supportsNativeSelection() {return gateway.supportsSelectedCreation();}

    @Override public boolean supportsNativeLimits() {return true;}

    @Override
    public SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command,SandboxExecutionLimits limits) {
        return execute(command,Objects.requireNonNull(limits),null);
    }

    @Override public boolean supportsNativeCapture() {return true;}

    @Override
    public SandboxNativeExecutionResult captureAndWait(ExecuteSandboxProcessCommand command,SandboxExecutionLimits limits) {
        var captured=new ArrayList<io.saasforge.sandbox.application.file.SandboxFileReadResult>();
        var result=execute(command,Objects.requireNonNull(limits),captured);
        return new SandboxNativeExecutionResult(result,captured);
    }

    private SandboxExecutionResult execute(ExecuteSandboxProcessCommand command,SandboxExecutionLimits limits,
            List<io.saasforge.sandbox.application.file.SandboxFileReadResult> captured) {
        ExecuteSandboxProcessCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant deadline = clock.instant().plus(requiredCommand.waitTimeout());
        if(limits!=null && limits.deadline().isBefore(deadline)) deadline=limits.deadline();
        checkNativeWindow(deadline,limits);
        if(limits!=null) {
            long bytes=0;
            for(var input:requiredCommand.inlineInputArtifacts()) bytes=Math.addExact(bytes,input.bytes().length);
            if(bytes>limits.maximumInputBytes()) throw new IllegalArgumentException("Sandbox native input budget exceeded");
        }
        ExecutionBinding binding = binding(requiredCommand);
        if(limits!=null) binding=new ExecutionBinding(binding.scope(),binding.actor(),binding.providerRouteCode(),binding.providerRouteVersion(),
                Math.min(binding.maximumInlineOutputBytes(),limits.maximumInlineOutputBytes()));
        Long sandboxId = null;
        Long processId = null;
        RuntimeException failure = null;
        boolean terminate = true;
        boolean managedArchive = limits == null && captured == null && !requiredCommand.outputPaths().isEmpty()
                && requiredCommand.authority() instanceof SandboxExecutionAuthority.User
                && artifactPort.supportsConfirmedOutputRecovery();
        try {
            checkNativeWindow(deadline,limits);
            String createKey = childKey(requiredCommand, "sandbox-create");
            boolean managedInput = limits == null && captured == null && !requiredCommand.inlineInputArtifacts().isEmpty()
                    && requiredCommand.authority() instanceof SandboxExecutionAuthority.User
                    && artifactPort.supportsManagedInputStaging();
            SecurityContext inputViewer = managedInput ? ((SandboxExecutionAuthority.User) requiredCommand.authority()).context() : null;
            if (managedInput && (inputViewer.authMethod() != AuthenticationMethod.BEARER || inputViewer.sessionId() == null)) {
                throw new IllegalArgumentException("Sandbox managed input requires an authenticated session");
            }
            var inputManifest = managedInput ? inputManifest(requiredCommand.inlineInputArtifacts()) : List.<SandboxInlineInputWitness.Input>of();
            var archiveDigest = managedArchive ? archiveExecutionDigest(requiredCommand) : null;
            CreateSandboxCommand legacyCreation = new CreateSandboxCommand(
                    binding.scope(),
                    binding.actor(),
                    requiredCommand.ownerType(),
                    requiredCommand.ownerRef(),
                    requiredCommand.templateCode(),
                    requiredCommand.templateVersion(),
                    requiredCommand.profileCode(),
                    requiredCommand.profileVersion(),
                    binding.providerRouteCode(),
                    binding.providerRouteVersion(),
                    createKey, requiredCommand.resourceScopes(), archiveDigest);
            boolean legacyInput = managedInput && instances.findCreation(binding.scope(), createKey)
                    .filter(original -> original.requestDigest().equals(
                            SandboxOperationFactory.creationIdentityDigest(legacyCreation)))
                    .isPresent();
            var creation = !managedInput || legacyInput ? legacyCreation : new CreateSandboxCommand(
                    legacyCreation.scope(), legacyCreation.actor(), legacyCreation.ownerType(), legacyCreation.ownerRef(),
                    legacyCreation.templateCode(), legacyCreation.templateVersion(), legacyCreation.profileCode(), legacyCreation.profileVersion(),
                    legacyCreation.providerRouteCode(), legacyCreation.providerRouteVersion(), createKey, legacyCreation.resourceScopes(),
                    archiveDigest, SandboxInlineInputWitness.digest(inputViewer.sessionId(), inputManifest, requiredCommand.waitTimeout()));
            var inlineCreation = managedInput && !legacyInput ? gateway.createForInlineExecution(creation) : null;
            SandboxInstanceView sandbox = inlineCreation != null ? inlineCreation.sandbox()
                    : limits != null && limits.selection() != null
                            ? gateway.createSelected(creation, limits.selection()) : gateway.create(creation);
            sandboxId = sandbox.sandboxId();
            if (inlineCreation != null && !inlineCreation.created()) {
                terminate = false;
                if (managedArchive && terminalOrTerminating(sandbox.status())) {
                    return recoverTerminatedExecution(requiredCommand, binding, sandbox, deadline);
                }
                return observeOriginalInlineExecution(requiredCommand, binding, sandbox, createKey);
            }
            if (managedArchive && terminalOrTerminating(sandbox.status())) {
                terminate = false;
                return recoverTerminatedExecution(requiredCommand, binding, sandbox, deadline);
            }
            if (legacyInput || managedInput && terminalOrTerminating(sandbox.status())) {
                terminate = false;
                throw new SandboxException(new SandboxError("SANDBOX_ORIGINAL_INPUT_UNAVAILABLE", SandboxErrorCategory.PERMANENT,
                        "The original Sandbox input staging is unavailable", false));
            }
            WaitOutcome create = waitForOperation(binding.scope(), sandboxId, createKey, deadline);
            if (!create.succeeded()) {
                return operationFailureResult(sandboxId, null, create);
            }

            SandboxProviderInstanceReference providerInstance = providerInstance(binding.scope(), sandboxId);
            SandboxInlineInputWitness inputWitness = managedInput ? new SandboxInlineInputWitness(inputViewer, creation,
                    inputManifest, requiredCommand.waitTimeout(), create.operation().id(),
                    instances.findById(binding.scope(), sandboxId).orElseThrow().fencingToken(), deadline) : null;
            try {
                stageInlineInputs(requiredCommand, binding, sandboxId, providerInstance, deadline, limits, captured != null, inputWitness);
            } catch (FileStorageWriteUnknownException unknown) {
                failure = unknown;
                return new SandboxExecutionResult(SandboxExecutionResult.Status.UNKNOWN, sandboxId, null, create.operation().id(),
                        null, Map.of(), List.of(), Map.of(),
                        new SandboxError("SANDBOX_INPUT_STORAGE_UNKNOWN", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                                "Sandbox input storage requires reconciliation", false), true);
            }

            checkNativeWindow(deadline,limits);
            var startCommand = startCommand(requiredCommand, binding, sandboxId);
            var process = gateway.startProcess(startCommand);
            processId = process.processId();
            WaitOutcome start = waitForOperation(binding.scope(), sandboxId, startCommand.idempotencyKey(), deadline);
            if (!start.succeeded()) {
                return operationFailureResult(sandboxId, processId, start);
            }

            SandboxProviderProcessReference providerProcess = providerProcess(binding.scope(), processId);
            WaitOutcome wait;
            SandboxOperationResultView waitResult;
            int poll = 0;
            while (true) {
                checkNativeWindow(deadline,limits);
                String waitKey = childKey(requiredCommand, poll == 0 ? "process-wait" : "process-wait:" + poll);
                Duration pollTimeout = remaining(deadline).compareTo(Duration.ofSeconds(20)) > 0
                        ? Duration.ofSeconds(20) : remaining(deadline);
                gateway.operate(new SandboxOperationCommand(
                        binding.scope(), binding.actor(), sandboxId, SandboxOperationType.PROCESS_WAIT,
                        new SandboxProcessWaitRequest(providerInstance, processId, providerProcess, pollTimeout), waitKey));
                wait = waitForOperation(binding.scope(), sandboxId, waitKey, deadline);
                if (!wait.succeeded()) {
                    return operationFailureResult(sandboxId, processId, wait);
                }
                waitResult = gateway.operationResult(new QuerySandboxOperationResultCommand(
                        binding.scope(), binding.actor(), wait.operation().id()));
                if (!"RUNNING".equals(waitResult.payload().get("status"))) {
                    break;
                }
                if (!clock.instant().isBefore(deadline)) {
                    return operationFailureResult(sandboxId, processId, new WaitOutcome(wait.operation(), true));
                }
                sleep(remaining(deadline));
                poll++;
            }
            int exitCode = exitCode(waitResult.payload());
            var archived = archiveOutputs(requiredCommand, binding, sandboxId, deadline, limits, captured, null);
            return executionResult(sandboxId, processId, waitResult, exitCode, archived);
        } catch (RuntimeException exception) {
            failure = exception;
            throw exception;
        } finally {
            if (sandboxId != null && terminate) {
                terminateBestEffort(requiredCommand, binding, sandboxId, deadline, failure);
            }
        }
    }

    private SandboxExecutionResult observeOriginalInlineExecution(ExecuteSandboxProcessCommand command, ExecutionBinding binding,
            SandboxInstanceView sandbox, String createKey) {
        Long sandboxId = sandbox.sandboxId();
        var original = instances.findCreation(binding.scope(), createKey).orElseThrow(
                DefaultSandboxExecutionFacade::originalOutcomeUnavailable);
        var create = requireOriginal(binding, sandboxId, SandboxOperationType.SANDBOX_CREATE, createKey);
        if (isTerminal(create.status()) && create.status() != SandboxOperationStatus.SUCCEEDED) {
            return operationFailureResult(sandboxId, null, new WaitOutcome(create, false));
        }
        if (terminalOrTerminating(sandbox.status())) {
            throw originalOutcomeUnavailable();
        }
        // Only the reservation winner may stage or clean up. An interrupted winner's live instance still expires normally.
        boolean expired = !original.requestedAt().plus(command.waitTimeout()).isAfter(clock.instant());
        return new SandboxExecutionResult(expired ? SandboxExecutionResult.Status.TIMED_OUT : SandboxExecutionResult.Status.UNKNOWN,
                sandboxId, null, create.id(), null, Map.of(), List.of(), Map.of(),
                new SandboxError(expired ? "SANDBOX_INLINE_EXECUTION_DEADLINE_EXCEEDED" : "SANDBOX_INLINE_EXECUTION_IN_PROGRESS",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        expired ? "The original Sandbox execution window expired" : "The original Sandbox execution is still unresolved",
                        false), true);
    }

    private SandboxExecutionResult recoverTerminatedExecution(ExecuteSandboxProcessCommand command, ExecutionBinding binding,
            SandboxInstanceView sandbox, Instant deadline) {
        Long sandboxId = sandbox.sandboxId();
        var instance = instances.findById(binding.scope(), sandboxId).orElseThrow(
                DefaultSandboxExecutionFacade::originalOutcomeUnavailable);
        boolean terminating = instance.status() == SandboxInstanceStatus.TERMINATING;
        long startingFence = instance.fencingToken();
        if (instance.status() != SandboxInstanceStatus.TERMINATED && !terminating) throw originalOutcomeUnavailable();
        requireAccepted(binding, sandboxId, SandboxOperationType.SANDBOX_CREATE, childKey(command, "sandbox-create"));
        var originalTermination = requireOriginal(binding, sandboxId, SandboxOperationType.SANDBOX_KILL,
                childKey(command, "sandbox-terminate"));
        String reason = originalTermination.origin().reason();
        if (!"EXECUTION_COMPLETE".equals(reason) && !"EXECUTION_FAILED".equals(reason)) throw originalOutcomeUnavailable();
        var cleanup = waitForOriginalTermination(originalTermination, deadline);
        if (!cleanup.succeeded()) {
            if (cleanup.timedOut() || cleanup.operation().status() == SandboxOperationStatus.UNKNOWN) {
                return operationFailureResult(sandboxId, null, cleanup);
            }
            throw originalOutcomeUnavailable();
        }
        var termination = cleanup.operation();
        var terminated = instances.findById(binding.scope(), sandboxId).orElseThrow(
                DefaultSandboxExecutionFacade::originalOutcomeUnavailable);
        if (terminated.status() != SandboxInstanceStatus.TERMINATED || terminated.fencingToken() < startingFence
                || (terminating && terminated.fencingToken() == startingFence)) throw originalOutcomeUnavailable();
        var process = gateway.recoverAcceptedProcessStart(startCommand(command, binding, sandboxId));
        int poll = 0;
        while (deadline.isAfter(clock.instant())) {
            String waitKey = childKey(command, poll == 0 ? "process-wait" : "process-wait:" + poll);
            var wait = requireAccepted(binding, sandboxId, SandboxOperationType.PROCESS_WAIT, waitKey);
            if (wait.updatedAt().isAfter(termination.createdAt())) throw originalOutcomeUnavailable();
            var result = gateway.operationResult(new QuerySandboxOperationResultCommand(binding.scope(), binding.actor(), wait.id()));
            if (!process.processId().equals(result.processId().orElse(null))) throw originalOutcomeUnavailable();
            if (!"RUNNING".equals(result.payload().get("status"))) {
                int exitCode = exitCode(result.payload());
                var archived = archiveOutputs(command, binding, sandboxId, deadline, null, null, termination.id());
                return executionResult(sandboxId, process.processId(), result, exitCode, archived);
            }
            poll++;
        }
        throw originalOutcomeUnavailable();
    }

    private WaitOutcome waitForOriginalTermination(SandboxOperation original, Instant deadline) {
        var current = original;
        while (!isTerminal(current.status()) && deadline.isAfter(clock.instant())) {
            sleep(remaining(deadline));
            var observed = operations.findById(original.scope(), original.id()).orElseThrow(
                    DefaultSandboxExecutionFacade::originalOutcomeUnavailable);
            if (!original.scope().equals(observed.scope()) || !original.id().equals(observed.id())
                    || !original.sandboxId().equals(observed.sandboxId()) || observed.operationType() != original.operationType()
                    || !original.idempotencyKey().equals(observed.idempotencyKey())
                    || !original.canonicalRequestDigest().equals(observed.canonicalRequestDigest())
                    || !original.origin().equals(observed.origin()) || observed.fencingToken() < current.fencingToken()) {
                throw originalOutcomeUnavailable();
            }
            current = observed;
        }
        return new WaitOutcome(current, !isTerminal(current.status()) || !deadline.isAfter(clock.instant()));
    }

    private SandboxOperation requireAccepted(ExecutionBinding binding, Long sandboxId, SandboxOperationType type, String key) {
        var operation = requireOriginal(binding, sandboxId, type, key);
        if (operation.status() != SandboxOperationStatus.SUCCEEDED) throw originalOutcomeUnavailable();
        return operation;
    }

    private SandboxOperation requireOriginal(ExecutionBinding binding, Long sandboxId, SandboxOperationType type, String key) {
        var operation = operations.findByIdempotencyKey(binding.scope(), sandboxId, key).orElseThrow(
                DefaultSandboxExecutionFacade::originalOutcomeUnavailable);
        var actor = binding.actor();
        if (!binding.scope().equals(operation.scope()) || !sandboxId.equals(operation.sandboxId())
                || operation.operationType() != type || !key.equals(operation.idempotencyKey())
                || operation.origin() == null || !actor.actorType().equals(operation.origin().actorType())
                || !Objects.equals(actor.actorId(), operation.origin().actorId())
                || !Objects.equals(actor.executionReference(), operation.origin().executionReference())) {
            throw originalOutcomeUnavailable();
        }
        return operation;
    }

    private static SandboxException originalOutcomeUnavailable() {
        return new SandboxException(new SandboxError("SANDBOX_CONFIRMED_OUTPUT_UNAVAILABLE", SandboxErrorCategory.PERMANENT,
                "The original confirmed Sandbox output is unavailable", false));
    }

    private static boolean terminalOrTerminating(SandboxInstanceStatus status) {
        return status == SandboxInstanceStatus.TERMINATING || status == SandboxInstanceStatus.TERMINATED
                || status == SandboxInstanceStatus.EXPIRED || status == SandboxInstanceStatus.FAILED;
    }

    private static StartSandboxProcessCommand startCommand(ExecuteSandboxProcessCommand command, ExecutionBinding binding, Long sandboxId) {
        var process = command.process();
        return new StartSandboxProcessCommand(binding.scope(), binding.actor(), sandboxId, process.executable(), process.args(),
                process.cwd(), process.environmentLiterals(), process.limits(), childKey(command, "process-start"));
    }

    private static SandboxExecutionResult executionResult(Long sandboxId, Long processId, SandboxOperationResultView waitResult,
            int exitCode, ArchivedOutputs archivedOutputs) {
        Map<String, Object> safeOutput = new LinkedHashMap<>(waitResult.payload());
        if (!archivedOutputs.inlineTextByPath().isEmpty()) {
            safeOutput.put("outputs", archivedOutputs.inlineTextByPath());
        }
        SandboxExecutionResult.Status status = exitCode == 0 ? SandboxExecutionResult.Status.SUCCEEDED
                : SandboxExecutionResult.Status.FAILED;
        return new SandboxExecutionResult(status, sandboxId, processId, waitResult.operationId(), exitCode, safeOutput,
                archivedOutputs.artifacts(), Map.of(), null, false);
    }

    private static String archiveExecutionDigest(ExecuteSandboxProcessCommand command) {
        var inputs = command.inlineInputArtifacts().stream().map(input -> List.of(input.targetPath().value(),
                SandboxContentDigests.sha256(input.bytes()), input.digest(), input.safeFilename(), input.contentType(),
                input.classification())).toList();
        var identity = List.of(command.process(), inputs, command.outputPaths().stream().sorted().toList(), command.waitTimeout());
        try {
            return SandboxContentDigests.sha256(ARCHIVE_IDENTITY.writeValueAsBytes(identity));
        } catch (JacksonException invalidCommand) {
            throw new IllegalArgumentException("Sandbox execution identity is unavailable", invalidCommand);
        }
    }

    private static List<SandboxInlineInputWitness.Input> inputManifest(List<SandboxInlineInputArtifact> inputs) {
        var manifest = inputs.stream().map(input -> {
            byte[] bytes = input.bytes();
            if (bytes.length == 0 || !input.digest().equals(SandboxContentDigests.sha256(bytes))) {
                throw new IllegalArgumentException("sandbox inline input digest or size mismatch");
            }
            return new SandboxInlineInputWitness.Input(input.targetPath(), input.safeFilename(), input.contentType(),
                    bytes.length, input.digest(), input.classification());
        }).toList();
        if (manifest.stream().mapToLong(SandboxInlineInputWitness.Input::size).sum() > MAX_TRANSFER_BYTES) {
            throw new IllegalArgumentException("sandbox input total exceeds 64 MiB");
        }
        return manifest;
    }

    private void stageInlineInputs(
            ExecuteSandboxProcessCommand command,
            ExecutionBinding binding,
            Long sandboxId,
            SandboxProviderInstanceReference providerInstance,
            Instant deadline,
            SandboxExecutionLimits limits,
            boolean capture,
            SandboxInlineInputWitness witness
    ) {
        long totalBytes = command.inlineInputArtifacts().stream().mapToLong(input -> input.bytes().length).sum();
        if (totalBytes > MAX_TRANSFER_BYTES) {
            throw new IllegalArgumentException("sandbox input total exceeds 64 MiB");
        }
        for (SandboxInlineInputArtifact input : command.inlineInputArtifacts()) {
            checkNativeWindow(deadline,limits);
            if (!input.digest().equals(SandboxContentDigests.sha256(input.bytes()))) {
                throw new IllegalArgumentException("sandbox inline input digest mismatch");
            }
            if(capture) {
                fileTransfers.writeFile(new WriteSandboxFileCommand(binding.scope(),binding.actor(),sandboxId,input.targetPath(),input.bytes(),
                        remaining(deadline),childKey(command,"inline-input:"+input.targetPath().value())));
                continue;
            }
            ByteArrayArtifactSource source = new ByteArrayArtifactSource(input.bytes(), input.digest());
            SandboxArtifactReference reference = artifactPort.stageInput(
                    binding.scope(),
                    new SandboxArtifactStagingRequest(
                            sandboxId,
                            "INPUT",
                            input.targetPath(),
                            input.safeFilename(),
                            input.contentType(),
                            input.bytes().length,
                            input.digest(),
                            source,
                            childKey(command, "stage-input:" + input.targetPath().value()), witness));
            writeInputArtifact(
                    command,
                    binding,
                    sandboxId,
                    providerInstance,
                    deadline,
                    new SandboxInputArtifactRef(reference, input.targetPath(), reference.sizeBytes(), input.classification()), witness);
        }
    }

    private void writeInputArtifact(
            ExecuteSandboxProcessCommand command,
            ExecutionBinding binding,
            Long sandboxId,
            SandboxProviderInstanceReference providerInstance,
            Instant deadline,
            SandboxInputArtifactRef input,
            SandboxInlineInputWitness witness
    ) {
        if (!input.reference().sandboxId().equals(sandboxId)) {
            throw new IllegalArgumentException("sandbox input reference does not belong to execution sandbox");
        }
        if (input.maximumBytes() > MAX_TRANSFER_BYTES) {
            throw new IllegalArgumentException("sandbox input artifact exceeds the 64 MiB transfer limit");
        }
        byte[] bytes;
        try (SandboxArtifactSource source = artifactPort.authorizeInput(
                binding.scope(),
                new SandboxArtifactInputRequest(
                        sandboxId,
                        input.reference(),
                        input.targetPath(),
                        input.purpose(), witness))) {
            if (source.sizeBytes() > input.maximumBytes()) {
                throw new IllegalArgumentException("sandbox input artifact exceeds maximumBytes");
            }
            bytes = readBounded(source, input.maximumBytes());
            if (!input.reference().digest().equals(source.digest()) || !source.digest().equals(SandboxContentDigests.sha256(bytes))
                    || bytes.length != source.sizeBytes() || bytes.length != input.reference().sizeBytes()) {
                throw new IllegalArgumentException("sandbox input artifact digest mismatch");
            }
        } catch (IOException exception) {
            throw new IllegalStateException("failed to read sandbox input artifact", exception);
        }
        if (witness != null) {
            fileTransfers.writeInlineInput(SandboxInlineInputWrite.verified(witness, input.reference(), bytes), remaining(deadline));
            return;
        }
        fileTransfers.writeFile(new WriteSandboxFileCommand(
                binding.scope(), binding.actor(), sandboxId, input.targetPath(), bytes, remaining(deadline),
                childKey(command, "file-write:" + input.targetPath().value())));
    }

    private ArchivedOutputs archiveOutputs(
            ExecuteSandboxProcessCommand command,
            ExecutionBinding binding,
            Long sandboxId,
            Instant deadline,
            SandboxExecutionLimits limits,
            List<io.saasforge.sandbox.application.file.SandboxFileReadResult> captured,
            Long terminationOperationId
    ) {
        if (command.outputPaths().isEmpty()) {
            return new ArchivedOutputs(List.of(), Map.of());
        }
        List<SandboxArtifactReference> artifacts = new ArrayList<>();
        Map<String, String> inlineTextByPath = new LinkedHashMap<>();
        long archivedBytes = 0;
        long maximumBytes=limits==null?MAX_TRANSFER_BYTES:limits.maximumOutputBytes();
        for (String outputPath : command.outputPaths().stream().sorted().toList()) {
            checkNativeWindow(deadline,limits);
            if (outputPath.contains("*")) {
                throw new IllegalArgumentException("sandbox execution currently archives exact output paths only");
            }
            SandboxWorkspacePath path = new SandboxWorkspacePath(outputPath);
            var viewer = captured == null && command.authority() instanceof SandboxExecutionAuthority.User user
                    ? user.context() : null;
            var archiveInstance = viewer == null ? null : instances.findById(binding.scope(), sandboxId).orElse(null);
            var readCommand = new ReadSandboxFileCommand(binding.scope(), binding.actor(), sandboxId, path,
                    maximumBytes - archivedBytes, remaining(deadline), childKey(command, "output-read:" + path.value()));
            var read = terminationOperationId == null ? fileTransfers.readFile(readCommand) : fileTransfers.readAcceptedFile(readCommand);
            byte[] bytes = read.bytes();
            long size = read.sizeBytes();
            archivedBytes += size;
            if(captured!=null) {
                captured.add(read);
                continue;
            }
            String digest = read.digest();
            Long readOperationId = read.readOperationIds().isEmpty() ? read.statOperationId()
                    : read.readOperationIds().getLast();
            if (size <= binding.maximumInlineOutputBytes()) {
                inlineTextByPath.put(path.value(), new String(bytes, StandardCharsets.UTF_8));
            }
            var request = new SandboxArtifactOutputRequest(
                            sandboxId,
                            readOperationId,
                            "OUTPUT",
                            path,
                            safeFilename(path.value()),
                            "application/octet-stream",
                            size,
                            digest,
                            new ByteArrayArtifactSource(bytes, digest),
                            childKey(command, "archive-output:" + path.value()),
                            archiveInstance == null ? null : new SandboxArtifactArchiveWitness(viewer,
                                    archiveInstance.fencingToken(), deadline, read.statOperationId(), read.readOperationIds()));
            artifacts.add(terminationOperationId == null ? artifactPort.archiveOutput(binding.scope(), request)
                    : artifactPort.recoverConfirmedOutput(binding.scope(), request, terminationOperationId));
        }
        return new ArchivedOutputs(artifacts, inlineTextByPath);
    }

    private WaitOutcome waitForOperation(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String idempotencyKey,
            Instant deadline
    ) {
        while (true) {
            SandboxOperation operation = operations.findByIdempotencyKey(scope, sandboxId, idempotencyKey)
                    .orElseThrow(() -> new SandboxException(new SandboxError(
                            "SANDBOX_OPERATION_NOT_FOUND",
                            SandboxErrorCategory.PERMANENT,
                            "Sandbox operation was not found",
                            false)));
            if (isTerminal(operation.status())) {
                return new WaitOutcome(operation, false);
            }
            if (!clock.instant().isBefore(deadline)) {
                return new WaitOutcome(operation, true);
            }
            sleep(remaining(deadline));
        }
    }

    private void terminateBestEffort(
            ExecuteSandboxProcessCommand command,
            ExecutionBinding binding,
            Long sandboxId,
            Instant deadline,
            RuntimeException failure
    ) {
        String terminateKey = childKey(command, "sandbox-terminate");
        try {
            gateway.requestTerminate(new RequestSandboxTerminateCommand(
                    binding.scope(),
                    binding.actor(),
                    sandboxId,
                    failure == null ? "EXECUTION_COMPLETE" : "EXECUTION_FAILED",
                    terminateKey));
            WaitOutcome terminated = waitForOperation(binding.scope(), sandboxId, terminateKey, deadline);
            if (!terminated.succeeded()) {
                log.warn(
                        "sandbox execution cleanup did not reach a successful terminal operation: sandboxId={} operationId={} status={} timedOut={}",
                        sandboxId,
                        terminated.operation().id(),
                        terminated.operation().status(),
                        terminated.timedOut()
                );
            }
        } catch (RuntimeException cleanupFailure) {
            log.warn(
                    "sandbox execution cleanup failed: sandboxId={} idempotencyKey={} exceptionType={}",
                    sandboxId,
                    terminateKey,
                    cleanupFailure.getClass().getName()
            );
            if (failure != null) {
                failure.addSuppressed(cleanupFailure);
            }
        }
    }

    private ExecutionBinding binding(ExecuteSandboxProcessCommand command) {
        if (command.authority() instanceof SandboxExecutionAuthority.User user) {
            SecurityContext context = user.context();
            return new ExecutionBinding(
                    new SandboxRuntimeScope(context.tenantId(), context.appId()),
                    new SandboxActorRef(
                            context.actor().actorType().name(),
                            context.actor().actorId()),
                    command.providerRouteCode(),
                    command.providerRouteVersion(),
                    positiveInlineOutputBytes(properties.getExecution().getDefaultInlineOutputBytes()));
        }
        if (command.authority() instanceof SandboxExecutionAuthority.System system) {
            SandboxSystemActorPolicy.SandboxSystemActorBinding configured = systemActorPolicy.requireBinding(command);
            return new ExecutionBinding(
                    system.scope(),
                    configured.actor(),
                    configured.providerRouteCode(),
                    configured.providerRouteVersion(),
                    configured.maximumInlineOutputBytes());
        }
        throw new IllegalArgumentException("unsupported sandbox execution authority");
    }

    private SandboxProviderInstanceReference providerInstance(SandboxRuntimeScope scope, Long sandboxId) {
        SandboxInstance instance = instances.findById(scope, sandboxId)
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_INSTANCE_NOT_FOUND",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox instance was not found",
                        false)));
        return instance.providerInstanceReference()
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_PROVIDER_INSTANCE_NOT_READY",
                        SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                        "Sandbox provider instance reference is not ready",
                        true)));
    }

    private SandboxProviderProcessReference providerProcess(SandboxRuntimeScope scope, Long processId) {
        SandboxProcess process = processes.findById(scope, processId)
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_PROCESS_NOT_FOUND",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox process was not found",
                        false)));
        return process.providerProcessId()
                .map(SandboxProviderProcessReference::new)
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_PROVIDER_PROCESS_NOT_READY",
                        SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                        "Sandbox provider process reference is not ready",
                        true)));
    }

    private SandboxExecutionResult operationFailureResult(Long sandboxId, Long processId, WaitOutcome outcome) {
        SandboxOperation operation = outcome.operation();
        SandboxExecutionResult.Status status;
        if (outcome.timedOut()) {
            status = SandboxExecutionResult.Status.TIMED_OUT;
        } else if (operation.status() == SandboxOperationStatus.UNKNOWN) {
            status = SandboxExecutionResult.Status.UNKNOWN;
        } else {
            status = SandboxExecutionResult.Status.FAILED;
        }
        SandboxError error = outcome.errorOrDefault();
        return new SandboxExecutionResult(
                status,
                sandboxId,
                processId,
                operation.id(),
                null,
                Map.of(),
                List.of(),
                Map.of(),
                error,
                status == SandboxExecutionResult.Status.UNKNOWN || status == SandboxExecutionResult.Status.TIMED_OUT);
    }

    private void checkNativeWindow(Instant deadline,SandboxExecutionLimits limits) {
        if(limits!=null && !clock.instant().isBefore(deadline)) throw new SandboxException(new SandboxError(
                "SANDBOX_NATIVE_DEADLINE_EXCEEDED",SandboxErrorCategory.LEASE_LOST,"Original Sandbox execution window expired",false));
    }

    private Duration remaining(Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            return Duration.ofMillis(1);
        }
        return remaining;
    }

    private void sleep(Duration remaining) {
        Duration pollInterval = properties.getExecution().getPollInterval();
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            pollInterval = Duration.ofMillis(200);
        }
        Duration sleep = remaining.compareTo(pollInterval) < 0 ? remaining : pollInterval;
        try {
            Thread.sleep(sleep.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SandboxException(new SandboxError(
                    "SANDBOX_WAIT_INTERRUPTED",
                    SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                    "Sandbox execution wait was interrupted",
                    true));
        }
    }

    private static boolean isTerminal(SandboxOperationStatus status) {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED
                || status == SandboxOperationStatus.UNKNOWN;
    }

    private static int exitCode(Map<String, Object> payload) {
        Object value = payload.get("exitCode");
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String string) {
            return Integer.parseInt(string);
        }
        throw new SandboxException(new SandboxError(
                "SANDBOX_EXIT_CODE_MISSING",
                SandboxErrorCategory.PERMANENT,
                "Sandbox process result does not include an exit code",
                false));
    }

    private static byte[] readBounded(SandboxArtifactSource source, long maximumBytes) throws IOException {
        if (maximumBytes > MAX_TRANSFER_BYTES) {
            throw new IllegalArgumentException("maximumBytes exceeds 64 MiB transfer limit");
        }
        try (InputStream input = source.openStream()) {
            byte[] bytes = input.readNBytes(Math.toIntExact(maximumBytes) + 1);
            if (bytes.length > maximumBytes) {
                throw new IllegalArgumentException("sandbox artifact exceeds maximumBytes");
            }
            return bytes;
        }
    }

    private static String safeFilename(String path) {
        int slash = path.lastIndexOf('/');
        String filename = slash >= 0 ? path.substring(slash + 1) : path;
        if (filename.isBlank()) {
            return "sandbox-output";
        }
        return filename;
    }

    private static String childKey(ExecuteSandboxProcessCommand command, String suffix) {
        return command.idempotencyKey() + ":" + suffix;
    }

    private static long positiveInlineOutputBytes(long value) {
        if (value <= 0) {
            throw new IllegalArgumentException("defaultInlineOutputBytes must be positive");
        }
        return value;
    }

    private record ExecutionBinding(
            SandboxRuntimeScope scope,
            SandboxActorRef actor,
            String providerRouteCode,
            int providerRouteVersion,
            long maximumInlineOutputBytes
    ) {
    }

    private record ArchivedOutputs(
            List<SandboxArtifactReference> artifacts,
            Map<String, String> inlineTextByPath
    ) {
    }

    private record WaitOutcome(
            SandboxOperation operation,
            boolean timedOut
    ) {

        private boolean succeeded() {
            return !timedOut && operation.status() == SandboxOperationStatus.SUCCEEDED;
        }

        private SandboxError errorOrDefault() {
            if (timedOut) {
                return new SandboxError(
                        "SANDBOX_OPERATION_TIMED_OUT",
                        SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                        "Sandbox operation did not finish before the deadline",
                        true);
            }
            if (operation.error() != null) {
                return operation.error();
            }
            return new SandboxError(
                    "SANDBOX_OPERATION_NOT_SUCCEEDED",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox operation ended without success",
                    false);
        }
    }

    private record ByteArrayArtifactSource(byte[] bytes, String digest) implements SandboxArtifactSource {

        private ByteArrayArtifactSource {
            Objects.requireNonNull(bytes, "bytes must not be null");
            bytes = bytes.clone();
            if (digest == null || !digest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("digest must be a sha256 digest");
            }
        }

        @Override
        public InputStream openStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public long sizeBytes() {
            return bytes.length;
        }

        @Override
        public void close() {
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }
}
