package io.saasforge.app.metadatachange.adapter.messaging;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Cache only a resource-owned allowlist after authorization and the native descriptor have been read. */
public final class MessagingMetadataProjectionCache {
    public static final NativeMetadataContentDefinition<Row> CONNECTION=definition("MESSAGING_CONNECTION","消息集群连接脱敏修订");
    public static final NativeMetadataContentDefinition<Row> BINDING=definition("MESSAGING_BINDING","消息发送目标修订");
    public static final NativeMetadataContentDefinition<Row> SUBSCRIPTION=definition("MESSAGING_SUBSCRIPTION","消息消费订阅修订");
    private final NativeMetadataContentCache cache;
    private final MetadataSnapshotCodec codec=new MetadataSnapshotCodec();
    private final JsonMapper json=new JsonMapper();
    public MessagingMetadataProjectionCache(NativeMetadataContentCache cache) { this.cache=cache; }
    private static NativeMetadataContentDefinition<Row> definition(String type,String name) {
        return NativeMetadataContentDefinition.create(type,name,List.of(new MetadataBodyField<>("projection_json",Row::body,Row::body)),Row::reference);
    }
    public Map<String,Object> project(MetadataContentReference reference,Supplier<Map<String,Object>> source) {
        var definition=switch(reference.identity().resourceType()) {
            case "MESSAGING_CONNECTION" -> CONNECTION;
            case "MESSAGING_BINDING" -> BINDING;
            case "MESSAGING_SUBSCRIPTION" -> SUBSCRIPTION;
            default -> throw new IllegalArgumentException("unsupported messaging projection");
        };
        Supplier<Row> direct=() -> new Row(reference,codec.project(reference.schemaVersion(),source.get()).canonicalJson());
        var row=cache==null?direct.get():cache.read(definition,NativeMetadataContentCache.scope(reference),direct,
                () -> new Row(reference,null),selected -> selected.contains(reference)?List.of(direct.get()):List.of());
        return json.readValue(row.body(),new TypeReference<Map<String,Object>>() { });
    }
    public static final class Row {
        private final MetadataContentReference reference;
        private String body;
        Row(MetadataContentReference reference,String body) { this.reference=reference;this.body=body; }
        public MetadataContentReference reference() { return reference; }
        public String body() { return body; }
        public void body(String value) { body=value; }
    }
}
