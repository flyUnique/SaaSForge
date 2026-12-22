package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiPromptPortableContentTest {
    @Test void preservesCompleteContentAndRequiresExplicitTargetModelAndPermission() {
        var nativeContent=new AiPromptInstallationService.Content(new AiPromptInstallationService.UseCaseDefinition("GENERIC",AiExecutionMode.values()[0],true,
                "source-private-permission","source-private-model",true),new AiPromptInstallationService.PromptDefinition("System {{value}}","User {{value}}",
                "{\"type\":\"object\",\"required\":[\"value\"]}","{\"type\":\"object\",\"additionalProperties\":false}",new BigDecimal("0.123456789012345678"),2048));
        var portable=AiPromptPortableContent.from(nativeContent);
        var encoded=AiPromptInstallationService.encode(portable);
        assertThat(encoded).doesNotContain("source-private-permission","source-private-model");
        assertThat(AiPromptPortableContent.decode(encoded)).isEqualTo(portable);
        var bindings=Map.<String,BindingValue>of("ai.model",new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE,
                new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),"target-model","f".repeat(64)),"ai.sensitive.permission",new BindingValue.PermissionReference(
                BindingValue.Kind.PERMISSION,new NativeMetadataOwner(MetadataScope.APP,2L,null),"target-permission"));
        var target=portable.toDefinition(bindings);
        assertThat(target.prompt()).isEqualTo(nativeContent.prompt());
        assertThat(target.useCase().modelProfileCode()).isEqualTo("target-model");
        assertThat(target.useCase().requiredSensitivePermission()).isEqualTo("target-permission");
        assertThat(target.useCase().allowRawInput()).isTrue();
        assertThatThrownBy(()->portable.toDefinition(Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->portable.toDefinition(Map.of("ai.model",bindings.get("ai.sensitive.permission"),"ai.sensitive.permission",bindings.get("ai.model"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUnknownPayloadFieldsInsteadOfInferringHistoricalDefaults() {
        assertThatThrownBy(()->AiPromptPortableContent.decode("{\"legacyTemplate\":\"ignored\"}" )).isInstanceOf(RuntimeException.class);
    }
}
