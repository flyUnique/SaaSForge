package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiContentPartType;
import io.saasforge.ai.port.AiMediaInputBinding;
import io.saasforge.ai.port.AiMediaInputVerifier;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Binds only URIs produced by this invocation's trusted image resolver to current durable artifacts/files. */
record FileParseVerifiedAiMedia(List<AiMediaInputBinding> bindings, AiMediaInputVerifier verifier, List<AiMessage> semanticMessages) {
    static FileParseVerifiedAiMedia create(ExecuteFileParseMultimodalAiCommand source, List<AiMessage> messages,
            FileParseArtifactRepository artifacts, FileApplicationService files) {
        var bindings = new ArrayList<AiMediaInputBinding>();
        Map<Long,List<URI>> transports = new HashMap<>();
        int artifactIndex=0;
        for (int m=0;m<messages.size();m++) for (int p=0;p<messages.get(m).contentParts().size();p++) {
            var part=messages.get(m).contentParts().get(p);
            if (part.type()!=AiContentPartType.IMAGE_URL) continue;
            if (artifactIndex>=source.orderedArtifacts().size()) throw new IllegalArgumentException("AI media count mismatch");
            var artifact=source.orderedArtifacts().get(artifactIndex++);
            bindings.add(new AiMediaInputBinding(m,p,artifact.artifactId()));
            transports.computeIfAbsent(artifact.artifactId(),ignored -> new ArrayList<>()).add(part.url());
        }
        if (artifactIndex!=source.orderedArtifacts().size()) throw new IllegalArgumentException("AI media count mismatch");
        AiMediaInputVerifier verifier=(context,id,uri) -> {
            if (!context.appId().equals(source.sourceAppId()) || !context.tenantId().equals(source.tenantId())
                    || !transports.getOrDefault(id,List.of()).contains(uri)) throw new IllegalArgumentException("AI media transport scope mismatch");
            var current=artifacts.findByRequestId(source.tenantId(),source.sourceAppId(),source.requestId()).stream()
                    .filter(a -> a.artifactId().equals(id)).toList();
            if (current.size()!=1) throw new IllegalArgumentException("AI media source unavailable");
            var value=current.getFirst();
            var accepted=source.orderedArtifacts().stream().filter(a -> a.artifactId().equals(id)).findFirst().orElseThrow();
            if (!value.equals(accepted)) throw new IllegalArgumentException("AI media source changed");
            var file=files.describeInternalFile(new DescribeInternalFileCommand(source.tenantId(),InternalFileReference.fileCode(value.fileCode()),
                    new ExpectedFileBinding("FILE_PARSE_REQUEST",source.requestId().toString(),value.artifactRole().name()),context.appContext()));
            if (!value.fileCode().equals(file.fileCode()) || value.sizeBytes()!=file.sizeBytes()
                    || !value.checksumSha256().equals(file.checksumSha256()) || !value.contentType().equals(file.contentType()))
                throw new IllegalArgumentException("AI media file identity mismatch");
            if ("data".equals(uri.getScheme())) {
                String prefix="data:"+value.contentType()+";base64,";
                if (!uri.toString().startsWith(prefix) || !Sha256Digests.bytes(Base64.getDecoder().decode(uri.toString().substring(prefix.length())))
                        .equals(value.checksumSha256())) throw new IllegalArgumentException("AI inline media digest mismatch");
            }
            return new AiVerifiedMediaIdentity(value.sourceAppId(),value.tenantId(),id,value.checksumSha256(),value.contentType(),value.width(),value.height());
        };
        var semantic=new ArrayList<AiMessage>();
        for (int m=0;m<messages.size();m++) {
            var message=messages.get(m); var parts=new ArrayList<>(message.contentParts());
            for (var binding:bindings) if(binding.messageIndex()==m) {
                var part=parts.get(binding.partIndex());
                parts.set(binding.partIndex(),AiContentPart.imageUrl(verifier.verify(source.context(),binding.mediaId(),part.url()).semanticReference()));
            }
            semantic.add(new AiMessage(message.role(),parts,message.toolCallId(),message.toolName()));
        }
        return new FileParseVerifiedAiMedia(List.copyOf(bindings),verifier,List.copyOf(semantic));
    }
}
