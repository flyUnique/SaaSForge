package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.Objects;

public final class MybatisAiPromptInstallationRepository implements AiPromptInstallationRepository {
    private final AiPromptInstallationMapper installation;
    public MybatisAiPromptInstallationRepository(AiPromptInstallationMapper installation){
        this.installation=Objects.requireNonNull(installation);
    }
    @Override public History history(NativeMetadataOwner owner,String code){
        if(!owner.scope().equals(MetadataScope.APP) && !owner.scope().equals(MetadataScope.TENANT) || code==null || code.isBlank()) throw new IllegalArgumentException("Explicit AI native scope required");
        var row=installation.history(owner,code);
        if(row.activeCount()>1) throw new IllegalStateException("AI native active selection is ambiguous");
        return new History(owner,code,row.count(),row.maximumOrdinal(),row.activeId(),row.digest());
    }
    @Override public boolean withdrawn(NativeMetadataOwner owner,String code,Long id,long counter){return installation.withdrawn(owner,code,id,counter);}
    @Override public void lockInheritedPrompt(Long appId,String code,Long id){
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || id==null || !id.toString().equals(installation.lockInheritedPrompt(appId,code,id))) throw new IllegalStateException("AI_PROMPT_INSTALLATION_CHANGED");
    }
    @Override public void markWithdrawn(NativeMetadataOwner owner,String code,Long id,long counter,Long actionId){
        if(installation.markWithdrawn(owner,code,id,counter,actionId)!=1) throw new IllegalStateException("AI withdrawal action missing");
    }
}
