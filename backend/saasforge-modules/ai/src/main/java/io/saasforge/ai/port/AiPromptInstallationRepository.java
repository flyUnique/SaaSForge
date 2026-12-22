package io.saasforge.ai.port;

import io.saasforge.metadata.installation.NativeMetadataOwner;

/** Exact scoped native history and qualified installation withdrawal, separate from author drafts and ordinary enabled configuration. */
public interface AiPromptInstallationRepository {
    History history(NativeMetadataOwner owner,String code);
    record History(NativeMetadataOwner owner,String code,long count,int maximumOrdinal,Long activeId,String digest) {
        public History {
            if(owner==null || code==null || code.isBlank() || count<0 || maximumOrdinal<0 || digest==null || !digest.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("AI native history is invalid");
        }
    }
    void lockInheritedPrompt(Long appId,String code,Long promptId);
    boolean withdrawn(NativeMetadataOwner owner,String code,Long useCaseId,long useCaseCounter);
    void markWithdrawn(NativeMetadataOwner owner,String code,Long useCaseId,long useCaseCounter,Long restorationActionId);
}
