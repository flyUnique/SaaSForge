package io.saasforge.fileparsing.application.operation;

import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Reads trusted source metadata and durable external-call facts without generating a processing URL. */
public final class FileParseRecoveryReadiness {

    private final FileParseInputItemRepository inputItems;
    private final FileParseArtifactRepository artifacts;
    private final FileApplicationService files;
    private final AppContextResolver apps;
    private final FileParseResourceAdmission admission;
    private final io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness nativeReadiness;

    public FileParseRecoveryReadiness(FileParseInputItemRepository inputItems, FileParseArtifactRepository artifacts,
            FileApplicationService files, AppContextResolver apps, FileParseResourceAdmission admission,
            io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness nativeReadiness) {
        this.inputItems = Objects.requireNonNull(inputItems, "inputItems must not be null");
        this.artifacts = Objects.requireNonNull(artifacts, "artifacts must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.apps = Objects.requireNonNull(apps, "apps must not be null");
        this.admission = Objects.requireNonNull(admission, "admission must not be null");
        this.nativeReadiness=Objects.requireNonNull(nativeReadiness,"native readiness must not be null");
    }

    public boolean isReady(FileParseRequestSnapshot request) {
        Objects.requireNonNull(request, "request must not be null");
        if(!nativeReadiness.isReady(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(request.tenantId(),request.sourceAppId()),request.requestId()))return false;
        if (admission.hasUnknownCalls(request.tenantId(), request.sourceAppId(), request.requestId())) return false;
        List<FileParseInputItem> items = inputItems.findByRequestId(request.tenantId(), request.sourceAppId(), request.requestId());
        Map<Long, FileParseInputItem> inputs = completeInputIndex(request, items);
        if (inputs.isEmpty()) return false;
        List<FileParseArtifact> persistedArtifacts = artifacts.findByRequestId(request.tenantId(), request.sourceAppId(), request.requestId());
        if (persistedArtifacts.isEmpty()) return false;
        AppContext app = apps.requireAppContext(request.sourceAppId());
        if (!request.sourceAppId().equals(app.appId())) return false;
        Set<Long> artifactIds = new HashSet<>();
        Set<Long> coveredInputs = new HashSet<>();
        for (FileParseArtifact artifact : persistedArtifacts) {
            if (!request.tenantId().equals(artifact.tenantId()) || !request.sourceAppId().equals(artifact.sourceAppId())
                    || !request.requestId().equals(artifact.requestId()) || !artifactIds.add(artifact.artifactId())) return false;
            if (artifact.inputItemId() != null) {
                FileParseInputItem input = inputs.get(artifact.inputItemId());
                if (input == null) return false;
                if (artifact.artifactRole().name().equals(bindingRole(input))) {
                    if (!sameSource(input, artifact)) return false;
                    coveredInputs.add(input.inputItemId());
                }
            }
            if (!fileReady(request, app, artifact)) return false;
        }
        return coveredInputs.containsAll(inputs.keySet());
    }

    private boolean fileReady(FileParseRequestSnapshot request, AppContext app, FileParseArtifact artifact) {
        try {
            InternalFileDescriptor file = files.describeInternalFile(new DescribeInternalFileCommand(request.tenantId(),
                    InternalFileReference.fileCode(artifact.fileCode()), new ExpectedFileBinding("FILE_PARSE_REQUEST",
                    request.requestId().toString(), artifact.artifactRole().name()), app));
            return artifact.fileCode().equals(file.fileCode()) && artifact.sizeBytes() == file.sizeBytes()
                    && artifact.contentType().equals(file.contentType()) && artifact.checksumSha256().equals(file.checksumSha256());
        } catch (FileNotFoundException | FileAccessDeniedException | FileValidationException unavailable) {
            return false;
        }
    }

    private static Map<Long, FileParseInputItem> completeInputIndex(FileParseRequestSnapshot request, List<FileParseInputItem> items) {
        Map<Long, FileParseInputItem> inputs = new HashMap<>();
        Set<Long> resolved = new HashSet<>();
        for (FileParseInputItem item : items) {
            if (!request.tenantId().equals(item.tenantId()) || !request.sourceAppId().equals(item.sourceAppId())
                    || !request.requestId().equals(item.requestId()) || inputs.putIfAbsent(item.inputItemId(), item) != null) return Map.of();
            if (item.parentInputItemId() == null) resolved.add(item.inputItemId());
        }
        if (resolved.isEmpty() || resolved.size() != request.inputItemCount()) return Map.of();
        for (FileParseInputItem item : items) {
            Set<Long> path = new HashSet<>();
            Long current = item.inputItemId();
            while (!resolved.contains(current)) {
                if (!path.add(current)) return Map.of();
                FileParseInputItem parent = inputs.get(current);
                if (parent == null) return Map.of();
                current = parent.parentInputItemId();
                if (current == null) return Map.of();
            }
            resolved.addAll(path);
        }
        return inputs;
    }

    private static boolean sameSource(FileParseInputItem input, FileParseArtifact artifact) {
        return input.fileCode().equals(artifact.fileCode()) && input.contentType().equals(artifact.contentType())
                && input.sizeBytes() == artifact.sizeBytes() && input.checksumSha256().equals(artifact.checksumSha256());
    }

    private static String bindingRole(FileParseInputItem item) {
        return switch (item.sourceKind()) {
            case BOUND_FILE, UPLOAD_FILE -> "INPUT";
            case ARCHIVE_MEMBER -> "ARCHIVE_MEMBER";
            case DERIVED_PAGE -> "PREPROCESS_PAGE";
        };
    }
}
