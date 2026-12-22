package io.saasforge.iam.core.directory;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public final class DirectoryEventDefinitionProvider implements EventDefinitionProvider {
    public String sourceModule() { return "iam"; }
    public String providerId() { return "iam-directory-events"; }
    public Collection<EventDefinition> definitions() {
        return List.of(new EventDefinition(ExternalIdentityStateChanged.EVENT_TYPE, "外部身份权限变更",
                "外部身份停用或解绑后复核已有会话", "iam", "sys_user_external_identity", 1, false,
                Map.of("identityId", new EventFieldDefinition("identityId", EventFieldType.LONG_ID,
                                true, false, false, false, "本地身份映射 ID"),
                        "sourceCode", new EventFieldDefinition("sourceCode", EventFieldType.STRING,
                                true, false, false, false, "目录来源代码"))));
    }
}
