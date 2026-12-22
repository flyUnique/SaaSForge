package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.security.ExecutionScope;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.StringNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Remaps a logical code to the target App's authorized current target; transports no source connection data. */
public final class MqRuleReferenceBindingProvider implements NativeBusinessReferenceBindingProvider {
    private final MessagingBindingUseCatalog catalog;
    private final MessagingTargetResolver targets;
    private final MetadataOwnerAuthorizationPort owners;
    private final PortableArtifactJson json;
    public MqRuleReferenceBindingProvider(MessagingBindingUseCatalog catalog, MessagingTargetResolver targets,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        this.catalog = catalog; this.targets = targets; this.owners = owners; this.json = json;
    }
    @Override public String namespace() { return "notification.rule.mq-target"; }
    @Override public CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        schema(scope,requirement);
        int pageNo = Math.addExact(query.offset() / query.limit(),1);
        int within = query.offset() % query.limit();
        var page = catalog.page(scope.access().securityContext(),"async-job",query.search(),pageNo,query.limit());
        var available = new ArrayList<>(page.items());
        if (within > 0 && (long) pageNo * query.limit() < page.total()) available.addAll(
                catalog.page(scope.access().securityContext(),"async-job",query.search(),pageNo+1,query.limit()).items());
        var values = available.stream().skip(within).limit(query.limit()).map(target -> resolve(scope,requirement,target.code())).flatMap(Optional::stream).toList();
        return new CandidatePage(values,(long) query.offset()+query.limit()<page.total()?Math.addExact(query.offset(),query.limit()):null);
    }
    @Override public Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String code) {
        String schema = schema(scope,requirement);
        if (code == null || !code.matches("[a-z0-9][a-z0-9._-]{1,127}")) return Optional.empty();
        return catalog.find(scope.access().securityContext(),"async-job",code).map(target -> {
            var context = scope.access().securityContext();
            var selector = MessageTargetSelector.named(code,context);
            var resolved = targets.inspectNamed(new MessagePublishCommand(ExecutionScope.APP,"async-job","notification:binding",context.tenantId(),context.appId(),context.traceId(),Map.of(),"{}",selector),code,context);
            if (resolved.channel().publishMode()!=MessagePublishMode.RELIABLE_OUTBOX) throw BindingContracts.invalid();
            String evidence = json.digestValue(Map.of("appId",context.appId().toString(),"code",code,"target",resolved.reference()));
            return new TargetReference(code,target.name(),schema,evidence,evidence);
        });
    }
    @Override public JsonNode nativeValue(BindingScope scope, EnvironmentRequirement requirement, String code, String nativeContractJson) {
        if (!schema(scope,requirement).equals(json.digest(nativeContractJson)) || resolve(scope,requirement,code).isEmpty()) throw BindingContracts.invalid();
        return StringNode.valueOf(code);
    }
    private String schema(BindingScope scope, EnvironmentRequirement requirement) {
        if (scope.owner().scope()==MetadataScope.GLOBAL || !scope.access().appId().equals(scope.owner().appId())) throw BindingContracts.invalid();
        for (String permission : List.of(scope.permission(),"notification:message:read")) {
            var allowed = owners.requireAllowed(scope.access().securityContext(),scope.owner(),permission);
            if (allowed==null || !allowed.owner().equals(scope.owner())) throw BindingContracts.invalid();
        }
        var contract = BindingContracts.read(requirement,Set.of("schemaVersion","namespace","schemaDigest"));
        String schema = BindingContracts.digest(contract,"schemaDigest");
        if (!requirement.kind().equals("BUSINESS_REFERENCE") || !namespace().equals(BindingContracts.text(contract,"namespace"))
                || !json.digestValue(Map.of("channel","async-job","publishMode","RELIABLE_OUTBOX")).equals(schema)) throw BindingContracts.invalid();
        return schema;
    }
}
