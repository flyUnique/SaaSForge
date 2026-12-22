package io.saasforge.app.metadatarelease.adapter;

import java.util.List;
import java.util.Map;

/** Native report closure projection. No copied payload or alternative selection authority. */
record ReportNativeRouteSnapshot(Long reportVersionId,String contentDigest,String dependenciesDigest,
        List<Dependency> dependencySnapshot,Map<String,Long> expectedResourceStates) {
    ReportNativeRouteSnapshot { dependencySnapshot=List.copyOf(dependencySnapshot); expectedResourceStates=Map.copyOf(expectedResourceStates); }
    enum ConfigurationOrigin { NONE, NATIVE_VERSION, CONFIGURATION_BINDING }
    record Dependency(String resourceType,String resourceCode,Long resourceId,Long versionId,String contentDigest,
            ConfigurationOrigin configurationOrigin,Long dataSourceVersionId,String dataSourceDigest,Long configRevisionId,String bindingDigest) {
        Dependency {
            java.util.Objects.requireNonNull(configurationOrigin,"configurationOrigin");
            if(configurationOrigin==ConfigurationOrigin.NONE) {
                if(dataSourceVersionId!=null || dataSourceDigest!=null || configRevisionId!=null || bindingDigest!=null) throw new IllegalArgumentException("Non-query dependency cannot carry connection facts");
            } else {
                if(!"EXCHANGE_QUERY_VERSION".equals(resourceType) || dataSourceVersionId==null || dataSourceVersionId<=0 || dataSourceDigest==null || !dataSourceDigest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Exact native data source version is required");
                if(configurationOrigin==ConfigurationOrigin.CONFIGURATION_BINDING) {
                    if(configRevisionId==null || configRevisionId<=0 || bindingDigest==null || !bindingDigest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Exact configuration binding is required");
                } else if(configRevisionId!=null || bindingDigest!=null) throw new IllegalArgumentException("Native version configuration has no installation binding");
            }
        }
    }
}
