package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.IamInitializationPortableContent;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.security.DataScopeType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamInitializationPortableContentTest {
    @Test void scopeDefinitionAndEveryGrantUseTheSameExplicitTargetBusinessBinding() {
        var type=DataScopeType.values()[0];
        var nativeContent=new IamInitializationInstallationService.Content("GENERIC","Name","Description","Publication",List.of(
                new IamTenantAppInitializationRoleDefinition("MEMBER","Member","INTERNAL","Member role")),List.of(
                new IamTenantAppInitializationDataScopeDefinition("generic-resource",type,"registered-namespace","source-private-key","Scope description")),List.of(),List.of(
                new IamTenantAppInitializationRoleDataScopeGrantDefinition("MEMBER","generic-resource",type,"registered-namespace","source-private-key")));
        var portable=IamInitializationPortableContent.from(nativeContent);
        var encoded=IamInitializationInstallationService.encode(portable);
        assertThat(encoded).doesNotContain("source-private-key");
        assertThat(IamInitializationPortableContent.decode(encoded)).isEqualTo(portable);
        var scope=portable.dataScopes().getFirst();
        var target=portable.toDefinition(Map.of(scope.bindingLogicalKey(),new BindingValue.BusinessReference("registered-namespace","actual-target-key",IamInitializationPortableContent.scopeSchema(scope))));
        assertThat(target.dataScopes().getFirst().bindingId()).isEqualTo("actual-target-key");
        assertThat(target.roleDataScopeGrants().getFirst().bindingId()).isEqualTo("actual-target-key");
        assertThat(target.templateName()).isEqualTo(nativeContent.templateName());
        assertThatThrownBy(()->portable.toDefinition(Map.of(scope.bindingLogicalKey(),new BindingValue.BusinessReference("different-namespace","actual-target-key",IamInitializationPortableContent.scopeSchema(scope)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->portable.toDefinition(Map.of(scope.bindingLogicalKey(),new BindingValue.BusinessReference("registered-namespace","actual-target-key","f".repeat(64)))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void nativeContentRejectsUndefinedRoleAndScopeGrantsBeforeWrites() {
        assertThatThrownBy(()->new IamInitializationInstallationService.Content("GENERIC","Name",null,null,List.of(),List.of(),List.of(
                new IamTenantAppInitializationRolePermissionGrantDefinition("MISSING","permission")),List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new IamInitializationInstallationService.Content("GENERIC","Name",null,null,List.of(
                new IamTenantAppInitializationRoleDefinition("MEMBER","Member","INTERNAL",null)),List.of(),List.of(),List.of(
                new IamTenantAppInitializationRoleDataScopeGrantDefinition("MEMBER","missing",DataScopeType.values()[0],null,null)))).isInstanceOf(IllegalStateException.class);
    }
}
