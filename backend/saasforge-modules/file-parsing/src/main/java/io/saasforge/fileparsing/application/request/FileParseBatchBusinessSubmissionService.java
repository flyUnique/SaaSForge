package io.saasforge.fileparsing.application.request;

import io.saasforge.error.ApplicationException;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.ArchiveExpansionCommand;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.ArchiveMaterializationCommand;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.ExpandedArchiveInput;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.InspectedArchiveInput;
import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService.NewItem;
import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService.Snapshot;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.security.SecurityContext;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class FileParseBatchBusinessSubmissionService {

    private static final String ZIP_CONTENT_TYPE = "application/zip";

    private final FileParseBusinessSubmissionService singleSubmissionService;
    private final FileParseArchiveExpansionService archiveExpansionService;
    private final FileParseSubmissionBatchService batchService;

    public FileParseBatchBusinessSubmissionService(
            FileParseBusinessSubmissionService singleSubmissionService,
            FileParseArchiveExpansionService archiveExpansionService,
            FileParseSubmissionBatchService batchService
    ) {
        this.singleSubmissionService = Objects.requireNonNull(singleSubmissionService, "singleSubmissionService must not be null");
        this.archiveExpansionService = Objects.requireNonNull(archiveExpansionService, "archiveExpansionService must not be null");
        this.batchService = Objects.requireNonNull(batchService, "batchService must not be null");
    }

    public SubmitBatchFileParseRequestResult submit(SubmitBatchBusinessFileParseCommand command) {
        SubmitBatchBusinessFileParseCommand required = Objects.requireNonNull(command, "command must not be null");
        String digest = requestDigest(required);
        var replay = batchService.findByIdempotencyKey(required.context(), required.batchIdempotencyKey());
        if (replay.isPresent()) {
            requireSameDigest(replay.get(), digest);
            return SubmitBatchFileParseRequestResult.from(replay.get(), true);
        }
        PreparedBatch prepared = prepare(required);
        Snapshot created = batchService.create(new FileParseSubmissionBatchService.CreateCommand(
                required.context(), required.profileCode(), required.businessReference().bizType(),
                required.businessReference().bizId(), required.batchIdempotencyKey(), digest, prepared.items()
        ));
        requireSameDigest(created, digest);
        processItems(required.context(), created, prepared.membersByPathDigest(), required.priority());
        return SubmitBatchFileParseRequestResult.from(
                batchService.refreshBatch(required.context(), created.batch().id()), false
        );
    }

    public SubmitBatchFileParseRequestResult get(SecurityContext context, Long batchId) {
        return SubmitBatchFileParseRequestResult.from(batchService.get(context, batchId), true);
    }

    public SubmitBatchFileParseRequestResult retryFailed(SecurityContext context, Long batchId, int priority) {
        Snapshot snapshot = batchService.get(context, batchId);
        Map<String, InspectedArchiveInput> members = reloadFailedArchiveMembers(context, snapshot);
        processItems(context, snapshot, members, priority);
        return SubmitBatchFileParseRequestResult.from(batchService.refreshBatch(context, batchId), false);
    }

    private PreparedBatch prepare(SubmitBatchBusinessFileParseCommand command) {
        List<NewItem> items = new ArrayList<>();
        Map<String, InspectedArchiveInput> members = new HashMap<>();
        Set<String> clientIdentities = new HashSet<>();
        int nextItemOrder = 0;
        for (SubmitFileParseInputItemCommand input : command.inputItems()) {
            FileParseSourceBinding binding = requireSourceBinding(input);
            if (!isZip(input)) {
                requireUniqueClientIdentity(clientIdentities, input.clientFileId(), input.fileCode());
                int itemOrder = nextItemOrder++;
                items.add(new NewItem(
                        itemOrder, input.itemOrder(), input.clientFileId(), input.clientFileId(),
                        input.fileCode(), input.safeFilename(), null, input.contentType(), input.sizeBytes(),
                        input.checksumSha256(), binding.bizRole(),
                        requestGroupKey(command.groupingMode(), input.contentType(), itemOrder), input.fileCode()
                ));
                continue;
            }
            List<InspectedArchiveInput> inspected = archiveExpansionService.inspect(new ArchiveExpansionCommand(
                    command.context(), input.fileCode(), binding, nextItemOrder
            ));
            for (InspectedArchiveInput member : inspected) {
                String pathDigest = sha256Hex(member.safePath());
                String clientFileId = derivedClientFileId(input.clientFileId(), input.fileCode(), pathDigest);
                requireUniqueClientIdentity(clientIdentities, clientFileId, input.fileCode());
                if (members.put(archiveMemberKey(input.fileCode(), pathDigest), member) != null) {
                    throw new IllegalArgumentException("archive member path digest collision");
                }
                int itemOrder = nextItemOrder++;
                items.add(new NewItem(
                        itemOrder, input.itemOrder(), clientFileId, input.clientFileId(), input.fileCode(),
                        member.safeFilename(), pathDigest, member.contentType(), member.sizeBytes(),
                        member.checksumSha256(), binding.bizRole(),
                        requestGroupKey(command.groupingMode(), member.contentType(), itemOrder), null
                ));
            }
        }
        if (items.isEmpty()) throw new IllegalArgumentException("batch contains no supported input items");
        return new PreparedBatch(List.copyOf(items), Map.copyOf(members));
    }

    private void processItems(
            SecurityContext context,
            Snapshot snapshot,
            Map<String, InspectedArchiveInput> members,
            int priority
    ) {
        Map<String, List<FileParseSubmissionItem>> groupedItems = new LinkedHashMap<>();
        snapshot.items().stream()
                .sorted(java.util.Comparator.comparingInt(FileParseSubmissionItem::itemOrder))
                .forEach(item -> groupedItems.computeIfAbsent(item.requestGroupKey(), ignored -> new ArrayList<>())
                        .add(item));
        for (List<FileParseSubmissionItem> storedGroup : groupedItems.values()) {
            List<FileParseSubmissionItem> eligible = storedGroup.stream()
                    .filter(item -> item.status() == FileParseSubmissionItemStatus.PREPARING
                            || item.status() == FileParseSubmissionItemStatus.FAILED)
                    .toList();
            if (eligible.isEmpty()) continue;
            if (eligible.size() != storedGroup.size()) {
                throw new IllegalStateException("file parse request group has inconsistent item states");
            }
            List<FileParseSubmissionItem> currentGroup = new ArrayList<>(batchService.markSubmitting(eligible));
            try {
                for (int index = 0; index < currentGroup.size(); index++) {
                    FileParseSubmissionItem current = currentGroup.get(index);
                    FileParseSourceBinding binding = binding(snapshot, current);
                    if (current.memberPathDigest() != null && current.fileCode() == null) {
                        InspectedArchiveInput member = Objects.requireNonNull(
                                members.get(archiveMemberKey(current.sourceFileCode(), current.memberPathDigest())),
                                "preflighted archive member is unavailable"
                        );
                        ExpandedArchiveInput expanded = archiveExpansionService.materialize(
                                new ArchiveMaterializationCommand(context, current.sourceFileCode(), binding, member)
                        );
                        current = batchService.recordMaterialized(current, expanded.fileCode());
                        currentGroup.set(index, current);
                    }
                }
                SubmitFileParseRequestResult submitted = singleSubmissionService.submit(new SubmitBusinessFileParseCommand(
                        context,
                        snapshot.batch().profileCode(),
                        parseInputs(snapshot, currentGroup),
                        new FileParseBusinessReference(snapshot.batch().bizType(), snapshot.batch().bizId()),
                        groupIdempotencyKey(
                                snapshot.batch().idempotencyKey(), currentGroup.getFirst().requestGroupKey()),
                        priority
                ));
                batchService.recordAccepted(currentGroup, submitted.requestId(), submitted.asyncJobId());
            } catch (RuntimeException exception) {
                batchService.recordFailed(currentGroup, safeErrorCode(exception), safeErrorSummary(exception));
            }
        }
    }

    private static List<SubmitFileParseInputItemCommand> parseInputs(
            Snapshot snapshot,
            List<FileParseSubmissionItem> items
    ) {
        List<SubmitFileParseInputItemCommand> inputs = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            FileParseSubmissionItem item = items.get(index);
            inputs.add(new SubmitFileParseInputItemCommand(
                    Objects.requireNonNull(item.fileCode(), "materialized fileCode must not be null"),
                    item.clientFileId(), item.safeFilename(), item.contentType(), item.sizeBytes(),
                    item.checksumSha256(), index, FileParseInputSourceKind.BOUND_FILE, binding(snapshot, item)
            ));
        }
        return List.copyOf(inputs);
    }

    private static FileParseSourceBinding binding(Snapshot snapshot, FileParseSubmissionItem item) {
        return new FileParseSourceBinding(
                snapshot.batch().bizType(), snapshot.batch().bizId(), item.bizRole()
        );
    }

    private Map<String, InspectedArchiveInput> reloadFailedArchiveMembers(SecurityContext context, Snapshot snapshot) {
        Map<String, InspectedArchiveInput> found = new HashMap<>();
        Map<String, List<FileParseSubmissionItem>> bySource = snapshot.items().stream()
                .filter(item -> item.status() == FileParseSubmissionItemStatus.FAILED)
                .filter(item -> item.memberPathDigest() != null)
                .filter(item -> item.fileCode() == null)
                .collect(java.util.stream.Collectors.groupingBy(FileParseSubmissionItem::sourceFileCode));
        for (Map.Entry<String, List<FileParseSubmissionItem>> entry : bySource.entrySet()) {
            FileParseSubmissionItem sample = entry.getValue().getFirst();
            FileParseSourceBinding binding = new FileParseSourceBinding(
                    snapshot.batch().bizType(), snapshot.batch().bizId(), sample.bizRole()
            );
            List<InspectedArchiveInput> inspected = archiveExpansionService.inspect(new ArchiveExpansionCommand(
                    context, entry.getKey(), binding, 0
            ));
            for (InspectedArchiveInput member : inspected) {
                String pathDigest = sha256Hex(member.safePath());
                found.put(archiveMemberKey(entry.getKey(), pathDigest), member);
            }
        }
        return found;
    }

    private static boolean isZip(SubmitFileParseInputItemCommand input) {
        return ZIP_CONTENT_TYPE.equals(input.contentType().toLowerCase(Locale.ROOT));
    }

    private static FileParseSourceBinding requireSourceBinding(SubmitFileParseInputItemCommand input) {
        if (input.sourceBinding() == null) throw new IllegalArgumentException("batch input sourceBinding must not be null");
        return input.sourceBinding();
    }

    private static String requestDigest(SubmitBatchBusinessFileParseCommand command) {
        MessageDigest digest = sha256();
        addDigestPart(digest, command.profileCode());
        addDigestPart(digest, command.businessReference().bizType());
        addDigestPart(digest, command.businessReference().bizId());
        addDigestPart(digest, Integer.toString(command.priority()));
        addDigestPart(digest, command.groupingMode().name());
        for (SubmitFileParseInputItemCommand input : command.inputItems()) {
            addDigestPart(digest, Integer.toString(input.itemOrder()));
            addDigestPart(digest, input.fileCode());
            addDigestPart(digest, input.clientFileId());
            addDigestPart(digest, input.safeFilename());
            addDigestPart(digest, input.contentType());
            addDigestPart(digest, Long.toString(input.sizeBytes()));
            addDigestPart(digest, input.checksumSha256());
            addDigestPart(digest, input.sourceBinding() == null ? null : input.sourceBinding().bizRole());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void addDigestPart(MessageDigest digest, String value) {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String derivedClientFileId(String sourceClientFileId, String sourceFileCode, String pathDigest) {
        String source = sourceClientFileId == null ? sourceFileCode : sourceClientFileId;
        return source + ":" + pathDigest;
    }

    private static String archiveMemberKey(String sourceFileCode, String pathDigest) {
        return sourceFileCode + ":" + pathDigest;
    }

    private static void requireUniqueClientIdentity(Set<String> identities, String clientFileId, String fileCode) {
        String identity = clientFileId == null ? "file:" + fileCode : "client:" + clientFileId;
        if (!identities.add(identity)) throw new IllegalArgumentException("batch contains duplicate client file identity");
    }

    private static String requestGroupKey(
            FileParseBatchRequestGroupingMode groupingMode,
            String contentType,
            int itemOrder
    ) {
        if (groupingMode == FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
                && contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            return "images";
        }
        return "item-" + itemOrder;
    }

    private static String groupIdempotencyKey(String batchKey, String requestGroupKey) {
        return "batch:" + sha256Hex(batchKey) + ":" + requestGroupKey;
    }

    private static String safeErrorCode(RuntimeException exception) {
        return exception instanceof ApplicationException applicationException
                ? applicationException.errorCode() : "FILE_PARSE_SUBMISSION_FAILED";
    }

    private static String safeErrorSummary(RuntimeException exception) {
        return exception instanceof ApplicationException
                ? "file submission was rejected" : "file submission failed";
    }

    private static void requireSameDigest(Snapshot snapshot, String digest) {
        if (!snapshot.batch().requestDigest().equals(digest)) {
            throw new io.saasforge.error.ApplicationException(
                    io.saasforge.error.ErrorType.CONFLICT,
                    "FILE_PARSE_SUBMISSION_BATCH_CONFLICT",
                    "idempotency key was already used for different submission content"
            );
        }
    }

    private record PreparedBatch(List<NewItem> items, Map<String, InspectedArchiveInput> membersByPathDigest) {
    }
}
