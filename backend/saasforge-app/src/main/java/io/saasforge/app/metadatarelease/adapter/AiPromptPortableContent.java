package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Selected prompt content and explicitly current configuration; target references are never copied from the source. */
public record AiPromptPortableContent(String useCaseCode,AiExecutionMode executionMode,boolean allowRawInput,boolean enabled,
        String modelLogicalKey,String sensitivePermissionLogicalKey,AiPromptInstallationService.PromptDefinition prompt,
        AiPromptInstallationService.ConfigurationBoundary configurationBoundary,String sourcePromptDigest,String sourceConfigurationDigest) {
    public AiPromptPortableContent {
        if(useCaseCode==null || useCaseCode.isBlank() || useCaseCode.length()>128 || !"ai.model".equals(modelLogicalKey)
                || sensitivePermissionLogicalKey!=null && !"ai.sensitive.permission".equals(sensitivePermissionLogicalKey)
                || allowRawInput && sensitivePermissionLogicalKey==null
                || configurationBoundary!=AiPromptInstallationService.ConfigurationBoundary.CURRENT_USE_CASE_AT_EXPORT
                || sourcePromptDigest==null || !sourcePromptDigest.matches("[0-9a-f]{64}")
                || sourceConfigurationDigest==null || !sourceConfigurationDigest.matches("[0-9a-f]{64}")) throw invalid();
        Objects.requireNonNull(executionMode);Objects.requireNonNull(prompt);
        if(!sourcePromptDigest.equals(AiPromptInstallationService.digest(prompt))) throw invalid();
    }
    public static AiPromptPortableContent from(AiPromptInstallationService.Content content) {
        var config=content.useCase();
        return new AiPromptPortableContent(config.useCaseCode(),config.executionMode(),config.allowRawInput(),config.enabled(),"ai.model",
                config.requiredSensitivePermission()==null?null:"ai.sensitive.permission",content.prompt(),
                AiPromptInstallationService.ConfigurationBoundary.CURRENT_USE_CASE_AT_EXPORT,AiPromptInstallationService.digest(content.prompt()),AiPromptInstallationService.digest(config));
    }
    public Map<String,BindingValue.Kind> bindingSlots() {
        Map<String,BindingValue.Kind> result=new LinkedHashMap<>();result.put(modelLogicalKey,BindingValue.Kind.MODEL_PROFILE);
        if(sensitivePermissionLogicalKey!=null) result.put(sensitivePermissionLogicalKey,BindingValue.Kind.PERMISSION);return Map.copyOf(result);
    }
    public AiPromptInstallationService.Content toDefinition(Map<String,BindingValue> bindings) {
        if(!bindings.keySet().equals(bindingSlots().keySet()) || !(bindings.get(modelLogicalKey) instanceof BindingValue.CodeReference model)
                || model.kind()!=BindingValue.Kind.MODEL_PROFILE || !model.owner().equals(new NativeMetadataOwner(MetadataScope.GLOBAL,null,null))) throw invalid();
        String permission=null;
        if(sensitivePermissionLogicalKey!=null) {
            if(!(bindings.get(sensitivePermissionLogicalKey) instanceof BindingValue.PermissionReference selected) || selected.kind()!=BindingValue.Kind.PERMISSION) throw invalid();
            permission=selected.code();
        }
        return new AiPromptInstallationService.Content(new AiPromptInstallationService.UseCaseDefinition(useCaseCode,executionMode,allowRawInput,permission,model.code(),enabled),prompt);
    }
    public static AiPromptPortableContent decode(String value) {return AiPromptInstallationService.decode(value,AiPromptPortableContent.class);}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("AI_PROMPT_PORTABLE_INVALID");}
}
