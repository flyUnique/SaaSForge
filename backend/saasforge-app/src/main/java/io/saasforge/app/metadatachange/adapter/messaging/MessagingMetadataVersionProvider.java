package io.saasforge.app.metadatachange.adapter.messaging;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.core.MetadataRuntimeSupport;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.service.MessagingConfigurationAccess;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;

/** The three native revision tables are the sole history body authority; action history remains separate. */
public final class MessagingMetadataVersionProvider implements MetadataVersionProvider {
    private final MessagingResourceKind kind;
    private final MessagingConnectionRepository connections;
    private final MessagingBindingRepository bindings;
    private final MessagingSubscriptionRepository subscriptions;
    private final NativeMetadataVersionSupport support;
    private final MessagingMetadataProjectionCache projections;
    public MessagingMetadataVersionProvider(MessagingResourceKind kind,MessagingConnectionRepository connections,MessagingBindingRepository bindings,
            MessagingSubscriptionRepository subscriptions,MetadataSnapshotCodec codec,MessagingMetadataProjectionCache projections) {
        this.kind=Objects.requireNonNull(kind);this.connections=Objects.requireNonNull(connections);this.bindings=Objects.requireNonNull(bindings);
        this.subscriptions=Objects.requireNonNull(subscriptions);this.projections=Objects.requireNonNull(projections);
        support=new NativeMetadataVersionSupport(resourceType(),Set.of(MetadataScope.APP,MetadataScope.GLOBAL),codec);
    }
    @Override public String resourceType() { return "MESSAGING_"+kind.name(); }
    @Override public MetadataRuntimeSupport runtimeSupport() {
        return new MetadataRuntimeSupport(MetadataRuntimeSupport.Selector.NATIVE_ALIAS,Set.of(MetadataScope.APP,MetadataScope.GLOBAL),
                "MESSAGING_EXACT_TARGET_AND_ACTIVATION",false,false,"MESSAGING_ACTIVATION_IS_NATIVE_AUTHORITY",null);
    }
    @Override public void requireRead(SecurityContext context,MetadataIdentity identity) {
        support.requireReadContext(context,identity);
        String resource=kind.name().toLowerCase(Locale.ROOT);
        MessagingConfigurationAccess.require(context,owner(identity),resource,"read");
        NativeMetadataProviderSupport.requirePermission(context,"messaging:"+resource+":read");
    }
    @Override public MetadataRevision get(SecurityContext context,MetadataIdentity identity,Long revisionId) {
        requireRead(context,identity);NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent=parent(identity);var owner=owner(identity);
        var row=switch(kind) {
            case CONNECTION -> nativeRow(connections.findRevision(owner,revisionId).orElseThrow(NativeMetadataProviderSupport::notFound));
            case BINDING -> nativeRow(bindings.findRevision(owner,revisionId).orElseThrow(NativeMetadataProviderSupport::notFound));
            case SUBSCRIPTION -> nativeRow(subscriptions.findRevision(owner,revisionId).orElseThrow(NativeMetadataProviderSupport::notFound));
        };
        return revision(identity,parent,row);
    }
    @Override public MetadataRevisionPage list(SecurityContext context,MetadataIdentity identity,int pageNo,int pageSize) {
        requireRead(context,identity);NativeMetadataVersionSupport.requirePage(pageNo,pageSize);var parent=parent(identity);var owner=owner(identity);
        MessagingPage<?> page=switch(kind) {
            case CONNECTION -> connections.revisions(owner,parent.id(),pageNo,pageSize);
            case BINDING -> bindings.revisions(owner,parent.id(),pageNo,pageSize);
            case SUBSCRIPTION -> subscriptions.revisions(owner,parent.id(),pageNo,pageSize);
        };
        return new MetadataRevisionPage(page.items().stream().map(row -> revision(identity,parent,nativeRow(row))).toList(),page.total());
    }
    private Parent parent(MetadataIdentity identity) {
        var owner=owner(identity);String code=identity.resourceKey();
        return switch(kind) {
            case CONNECTION -> { var root=connections.findByCode(owner,code).orElseThrow(NativeMetadataProviderSupport::notFound);
                yield new Parent(root.id(),root.owner(),root.code(),root.status(),root.activeRevisionId(),null); }
            case BINDING -> { var root=bindings.findByCode(owner,code).orElseThrow(NativeMetadataProviderSupport::notFound);
                yield new Parent(root.id(),root.owner(),root.code(),root.status(),root.activeRevisionId(),root.channelCode()); }
            case SUBSCRIPTION -> { var root=subscriptions.findByCode(owner,code).orElseThrow(NativeMetadataProviderSupport::notFound);
                yield new Parent(root.id(),root.owner(),root.code(),root.status(),root.activeRevisionId(),null); }
        };
    }
    private MetadataRevision revision(MetadataIdentity identity,Parent parent,NativeRow row) {
        if (!owner(identity).equals(parent.owner()) || !identity.resourceKey().equals(parent.code()) || !row.owner().equals(parent.owner()) || !row.parentId().equals(parent.id())) throw notFound();
        String contentRevision=row.id()+":revision:"+row.revisionNo();
        var fields=projections.project(new MetadataContentReference(identity,row.id(),contentRevision,1,null,null),() -> {
            var selected=new LinkedHashMap<>(row.fields());selected.put("code",parent.code());
            if (parent.channel()!=null) selected.put("channelCode",parent.channel());
            return selected;
        });
        return support.revision(identity,row.id(),row.revisionNo(),row.actor(),row.createdAt(),"IMMUTABLE_REVISION",
                parent.status()==MessagingConfigurationStatus.ACTIVE && row.id().equals(parent.activeRevisionId()),contentRevision,1,fields);
    }
    private NativeRow nativeRow(Object value) {
        var fields=new LinkedHashMap<String,Object>();
        return switch(value) {
            case MessagingConnectionRevision row -> {
                fields.put("settings",row.settings());fields.put("credentialConfigured",row.credential()!=null);
                yield new NativeRow(row.id(),row.owner(),row.connectionId(),row.revisionNo(),row.changedBy(),row.createdAt(),fields);
            }
            case MessagingBindingRevision row -> {
                fields.put("connection",row.connection());fields.put("connectionId",row.connectionId());fields.put("brokerType",row.brokerType());
                fields.put("destination",row.destination());fields.put("publishMode",row.publishMode());fields.put("protocolVersion","2");
                yield new NativeRow(row.id(),row.owner(),row.bindingId(),row.revisionNo(),row.changedBy(),row.createdAt(),fields);
            }
            case MessagingSubscriptionRevision row -> {
                fields.put("binding",row.binding());fields.put("connectionId",row.connectionId());fields.put("workerGroup",row.workerGroup());
                fields.put("settings",row.settings());fields.put("physicalGroup",row.physicalGroup());fields.put("physicalQueue",row.physicalQueue());
                yield new NativeRow(row.id(),row.owner(),row.subscriptionId(),row.revisionNo(),row.changedBy(),row.createdAt(),fields);
            }
            default -> throw new IllegalArgumentException("unsupported messaging native revision");
        };
    }
    private static MetadataOwner owner(MetadataIdentity identity) { return new MetadataOwner(identity.scope(),identity.appId(),identity.tenantId()); }
    private record Parent(Long id,MetadataOwner owner,String code,MessagingConfigurationStatus status,Long activeRevisionId,String channel) { }
    private record NativeRow(Long id,MetadataOwner owner,Long parentId,long revisionNo,Long actor,Instant createdAt,Map<String,Object> fields) { }
}
