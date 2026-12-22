package io.saasforge.ai.application;

import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import java.net.URI;
import java.util.ArrayList;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Single admitted model call. Raw retention precedes decoding, projection and caller acceptance. */
public final class NativeAiModelTurnService {
    @FunctionalInterface public interface MediaResolver {
        /** Verify actual owned media/File identity before returning a fresh transport; never accept a client URL. */
        URI resolve(AiVerifiedMediaIdentity identity);
    }
    private final AiNativeModelRepository repository;
    private final AiNativeModelTargetResolver targets;
    public NativeAiModelTurnService(AiNativeModelRepository repository,AiNativeModelTargetResolver targets) {
        this.repository=Objects.requireNonNull(repository);this.targets=Objects.requireNonNull(targets);
    }
    public AiNativeModelRepository.Fact dispatch(AiNativeModelRepository.Fact original,MediaResolver media,Runnable currentAuthority) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("AI_NATIVE_IO_IN_TRANSACTION");
        if(!repository.claim(original))return required(original);
        io.saasforge.ai.port.AiResolvedModelProfile resolved;AiModelRequest transport;
        try {
            var accepted=original.call();var target=accepted.target();
            var binding=targets.resolve(accepted.sourceAppId(),target.profile().code(),target.profileVersion());resolved=binding.resolved();
            if(!target.providerBindingDigest().equals(binding.providerBindingDigest()) || !target.profile().equals(resolved.profile())
                    || !resolved.supportedCapabilities().contains(AiProviderCapability.STRUCTURED_OUTPUT))throw new IllegalArgumentException("AI_NATIVE_TARGET_DRIFT");
            accepted.validateRequest(original.request());transport=transport(original,media);currentAuthority.run();
        } catch(RuntimeException rejected) {
            repository.knownFailure(original,"AI_NATIVE_PRE_DISPATCH_REJECTED",false);return required(original);
        }
        try {
            var response=resolved.provider().generate(transport.withAttempt(new AiHttpProviderAttempt(original)));
            repository.returned(original,response);
        } catch(io.saasforge.ai.adapter.provider.ProviderException failure) {
            if(failure.outcomeKnown())repository.knownFailure(original,safe(failure.code()),failure.retryable());
            else repository.unknown(original,safe(failure.code()));
        } catch(RuntimeException uncertain) {
            // Retryability alone never proves whether the original provider executed the request.
            repository.unknown(original,"AI_NATIVE_OUTCOME_UNCONFIRMED");
        }
        return required(original);
    }
    private AiModelRequest transport(AiNativeModelRepository.Fact original,MediaResolver resolver) {
        var messages=new ArrayList<AiMessage>();var request=original.request();
        for(int m=0;m<request.messages().size();m++) {
            var message=request.messages().get(m);var parts=new ArrayList<>(message.contentParts());
            for(var media:original.call().media())if(media.messageIndex()==m) {
                URI uri=Objects.requireNonNull(resolver.resolve(media.identity()));
                if(!java.util.Set.of("https","http","data").contains(uri.getScheme()))throw new IllegalArgumentException("AI_NATIVE_MEDIA_TRANSPORT_INVALID");
                parts.set(media.partIndex(),AiContentPart.imageUrl(uri));
            }
            messages.add(new AiMessage(message.role(),parts,message.toolCallId(),message.toolName()));
        }
        return new AiModelRequest(request.modelProfileCode(),request.modelName(),messages,request.temperature(),request.maxOutputTokens(),request.timeout(),
                request.responseSchema(),request.tools(),request.toolChoiceMode(),request.invocationContext());
    }
    private static String safe(String code) {return code!=null && code.matches("[A-Z][A-Z0-9_]{0,127}")?code:"AI_NATIVE_OUTCOME_UNCONFIRMED";}
    private AiNativeModelRepository.Fact required(AiNativeModelRepository.Fact original) {
        var actual=repository.find(original.call().tenantId(),original.call().sourceAppId(),original.id()).orElseThrow();
        if(!actual.call().equals(original.call()) || !actual.producerToken().equals(original.producerToken()))throw new IllegalStateException("AI_NATIVE_ORIGIN_DRIFT");return actual;
    }
}
