package io.saasforge.ai.application;

import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiContentPartType;
import io.saasforge.ai.port.AiMediaInputBinding;
import io.saasforge.ai.port.AiMediaInputVerifier;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Only verified IMAGE_URL positions may vary in transport; every other command fact remains exact. */
final class AiVerifiedMediaRequest {
    private final ExecuteGovernedModelTurnCommand original;
    private final ExecuteGovernedModelTurnCommand semantic;
    private final AiMediaInputVerifier verifier;
    private final Map<Position, Verified> verified;
    private AiVerifiedMediaRequest(ExecuteGovernedModelTurnCommand original, ExecuteGovernedModelTurnCommand semantic,
            AiMediaInputVerifier verifier, Map<Position, Verified> verified) {
        this.original = original; this.semantic = semantic; this.verifier = verifier; this.verified = Map.copyOf(verified);
    }
    static AiVerifiedMediaRequest verify(ExecuteGovernedModelTurnCommand command, List<AiMediaInputBinding> bindings,
            AiMediaInputVerifier verifier) {
        Objects.requireNonNull(verifier);
        Map<Position, Verified> verified = new HashMap<>();
        for (var binding : List.copyOf(bindings)) {
            if (binding.messageIndex() >= command.messages().size()) throw new IllegalArgumentException("media position out of range");
            var message = command.messages().get(binding.messageIndex());
            if (message.role() == AiMessageRole.TOOL || binding.partIndex() >= message.contentParts().size()) throw new IllegalArgumentException("invalid media position");
            var part = message.contentParts().get(binding.partIndex());
            if (part.type() != AiContentPartType.IMAGE_URL) throw new IllegalArgumentException("media binding must identify IMAGE_URL");
            var identity = verifier.verify(command.context(), binding.mediaId(), part.url());
            if (identity == null || !identity.sourceAppId().equals(command.context().appId()) || !identity.tenantId().equals(command.context().tenantId())
                    || !identity.mediaId().equals(binding.mediaId())) throw new IllegalArgumentException("verified media scope mismatch");
            if (verified.put(new Position(binding.messageIndex(),binding.partIndex()),new Verified(identity,part.url())) != null)
                throw new IllegalArgumentException("duplicate media position");
        }
        List<AiMessage> messages = rewrite(command.messages(), verified, true);
        var semantic = new ExecuteGovernedModelTurnCommand(command.context(),command.modelProfileCode(),messages,command.responseJsonSchema(),
                command.tools(),command.toolChoiceMode(),command.temperature(),command.maxOutputTokens(),command.bizType(),command.bizId(),
                command.idempotencyKey(),command.requestTimeout(),command.ownerSnapshot());
        return new AiVerifiedMediaRequest(command,semantic,verifier,verified);
    }
    ExecuteGovernedModelTurnCommand semanticCommand() { return semantic; }
    AiModelRequest transport(AiModelRequest accepted) {
        for (var value : verified.values()) {
            if (!value.identity().equals(verifier.verify(original.context(),value.identity().mediaId(),value.transport())))
                throw new IllegalArgumentException("verified media changed before dispatch");
        }
        return new AiModelRequest(accepted.modelProfileCode(),accepted.modelName(),rewrite(accepted.messages(),verified,false),accepted.temperature(),
                accepted.maxOutputTokens(),accepted.timeout(),accepted.responseSchema(),accepted.tools(),accepted.toolChoiceMode(),accepted.invocationContext());
    }
    private static List<AiMessage> rewrite(List<AiMessage> messages,Map<Position,Verified> verified,boolean semantic) {
        List<AiMessage> result = new ArrayList<>();
        for (int m=0;m<messages.size();m++) {
            var message=messages.get(m); List<AiContentPart> parts=new ArrayList<>();
            for (int p=0;p<message.contentParts().size();p++) {
                var part=message.contentParts().get(p); var value=verified.get(new Position(m,p));
                if (part.type()==AiContentPartType.IMAGE_URL) {
                    if (value==null || !semantic && !part.url().equals(value.identity().semanticReference())) throw new IllegalArgumentException("unverified media position");
                    parts.add(AiContentPart.imageUrl(semantic ? value.identity().semanticReference() : value.transport()));
                } else {
                    if (value!=null) throw new IllegalArgumentException("media position changed");
                    parts.add(part);
                }
            }
            result.add(new AiMessage(message.role(),parts,message.toolCallId(),message.toolName()));
        }
        return List.copyOf(result);
    }
    private record Position(int message,int part) { }
    private record Verified(AiVerifiedMediaIdentity identity,URI transport) { }
}
