package io.saasforge.fileparsing.application.toolflow.runtime.control;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import tools.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;

public final class ForeachControl {
    public List<FileParseFlowRuntimeRecords.ManifestItem> verify(List<FileParseFlowRuntimeRecords.ManifestItem> manifest,JsonNode source,int limit) {
        if(!source.isArray() || source.size()!=manifest.size() || manifest.size()>limit)throw new IllegalArgumentException("FLOW_MANIFEST_MISMATCH");
        var keys=new HashSet<String>();String digest=null;
        for(int i=0;i<manifest.size();i++) {
            var item=manifest.get(i);
            if(item.stableOrder()!=i || !keys.add(item.itemKey()) || item.inputPayload()==null
                    || !item.inputPayload().json().equals(JsonContractSupport.canonicalTree(source.get(i)))
                    || digest!=null && !digest.equals(item.collectionDigest()))throw new IllegalArgumentException("FLOW_MANIFEST_MISMATCH");
            digest=item.collectionDigest();
        }
        return manifest;
    }
}
