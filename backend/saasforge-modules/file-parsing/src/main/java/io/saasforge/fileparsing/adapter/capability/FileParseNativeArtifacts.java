package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import java.util.Comparator;
import java.util.List;

final class FileParseNativeArtifacts {
    private FileParseNativeArtifacts() { }

    static List<FileParseArtifact> forGroup(FileParseProcessorContext context, Long groupId) {
        var workspace = context.requireWorkspace();
        var group = workspace.groups().stream().filter(value -> value.groupId().equals(groupId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("native document group is unavailable"));
        if (!group.tenantId().equals(context.tenantId()) || !group.sourceAppId().equals(context.sourceAppId())
                || !group.requestId().equals(context.requestId())) throw new IllegalArgumentException("native group scope mismatch");
        if (group.state() != FileParseGroupState.CONFIRMED) throw new IllegalArgumentException("native document group requires confirmation");
        List<FileParseArtifact> sources = workspace.groupItems().stream().filter(item -> item.groupId().equals(groupId))
                .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder))
                .map(item -> workspace.artifacts().stream().filter(artifact -> artifact.artifactId().equals(item.artifactId()))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("native source artifact is unavailable"))).toList();
        if (sources.isEmpty()) throw new IllegalArgumentException("native group requires source artifacts");
        for (var source : sources) {
            if (!source.tenantId().equals(context.tenantId()) || !source.sourceAppId().equals(context.sourceAppId())
                    || !source.requestId().equals(context.requestId()) || source.artifactRole() != FileParseArtifactRole.NATIVE_TEXT
                    || !FileParseNativeContent.CONTENT_TYPES.contains(FileParseNativeContent.canonicalType(source.contentType()))) {
                throw new IllegalArgumentException("native source artifact scope or format mismatch");
            }
        }
        return sources;
    }

    static byte[] read(FileParseProcessorContext context, FileParseArtifact source, FileParseArtifactPort port) {
        if (source.sizeBytes() > FileParseNativeContent.MAX_BYTES) throw new IllegalArgumentException("native source exceeds byte limit");
        var content = port.readContent(new ReadFileParseArtifactContentCommand(context.tenantId(), context.sourceAppId(),
                context.requestId(), source.fileCode(), source.artifactRole(), "file-parse-native",
                FileParseNativeContent.CONTENT_TYPES));
        byte[] bytes = content.bytes();
        if (!source.checksumSha256().equals(FileParseContentDigests.sha256Hex(bytes)) || bytes.length != source.sizeBytes()
                || !FileParseNativeContent.canonicalType(source.contentType()).equals(FileParseNativeContent.canonicalType(content.contentType()))) {
            throw new IllegalArgumentException("native source content integrity mismatch");
        }
        return bytes;
    }
}
