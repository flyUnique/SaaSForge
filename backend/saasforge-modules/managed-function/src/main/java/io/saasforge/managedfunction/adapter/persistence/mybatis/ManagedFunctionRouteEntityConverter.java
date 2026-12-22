package io.saasforge.managedfunction.adapter.persistence.mybatis;

import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

public final class ManagedFunctionRouteEntityConverter {

    public ManagedFunctionRouteEntity toRouteEntity(
            ManagedFunctionRouteView route,
            Long actorUserId,
            Instant now
    ) {
        ManagedFunctionRouteEntity entity = new ManagedFunctionRouteEntity();
        entity.setAppId(route.appId());
        entity.setMetadataScope(route.scope().name());
        entity.setFunctionCode(route.functionCode());
        entity.setRouteConfigVersion(route.routeConfigVersion());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setCreatedBy(actorUserId);
        entity.setUpdatedBy(actorUserId);
        entity.setVersionNo(route.versionNo());
        return entity;
    }

    public ManagedFunctionRouteTargetEntity toTargetEntity(
            ManagedFunctionTargetSnapshot target,
            Long routeId,
            int sortNo,
            Instant now
    ) {
        ManagedFunctionRouteTargetEntity entity = new ManagedFunctionRouteTargetEntity();
        entity.setRouteId(routeId);
        entity.setCode(target.code());
        entity.setPlatform(target.platform().name());
        entity.setTransport(target.transport().name());
        entity.setInvocationMode(target.invocationMode().name());
        entity.setWeight(target.weight());
        entity.setEnabled(target.enabled());
        entity.setControlPlaneProfileCode(target.controlPlaneProfileCode());
        entity.setEndpoint(target.endpoint() == null ? null : target.endpoint().toString());
        entity.setRegion(target.region());
        entity.setFunctionName(target.functionName());
        entity.setQualifier(target.qualifier());
        entity.setSessionRoutingType(target.sessionRouting().type().name());
        entity.setSessionRoutingKeyName(target.sessionRouting().keyName());
        entity.setTimeoutMs(target.timeout().toMillis());
        entity.setSortNo(sortNo);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return entity;
    }

    public ManagedFunctionRouteView toView(
            ManagedFunctionRouteEntity route,
            List<ManagedFunctionRouteTargetEntity> targets
    ) {
        List<ManagedFunctionTargetSnapshot> snapshots = targets.stream()
                .map(target -> toSnapshot(target, route.getRouteConfigVersion()))
                .toList();
        return new ManagedFunctionRouteView(
                MetadataScope.valueOf(route.getMetadataScope()),
                route.getAppId(),
                route.getFunctionCode(),
                route.getRouteConfigVersion(),
                route.getUpdatedAt(),
                route.getVersionNo(),
                snapshots
        );
    }

    private ManagedFunctionTargetSnapshot toSnapshot(
            ManagedFunctionRouteTargetEntity target,
            String routeConfigVersion
    ) {
        return new ManagedFunctionTargetSnapshot(
                target.getCode(),
                ManagedFunctionPlatform.valueOf(target.getPlatform()),
                ManagedFunctionTransport.valueOf(target.getTransport()),
                InvocationMode.valueOf(target.getInvocationMode()),
                target.getWeight(),
                target.isEnabled(),
                target.getControlPlaneProfileCode(),
                target.getRegion(),
                target.getFunctionName(),
                target.getQualifier(),
                target.getEndpoint() == null ? null : URI.create(target.getEndpoint()),
                new ManagedFunctionSessionRouting(
                        ManagedFunctionSessionRoutingType.valueOf(target.getSessionRoutingType()),
                        target.getSessionRoutingKeyName()),
                Duration.ofMillis(target.getTimeoutMs()),
                routeConfigVersion
        );
    }
}
