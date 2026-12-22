package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;


import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxProviderRouteRepository implements SandboxProviderRouteRepository {

    private final NativeMetadataContentCache cache;
    private final SandboxProviderRouteMapper mapper;
    private final SandboxProviderRouteEntityConverter converter;

    public MybatisSandboxProviderRouteRepository(SandboxProviderRouteMapper mapper, SandboxProviderRouteEntityConverter converter) {
        this(mapper, converter, null);
    }

    public MybatisSandboxProviderRouteRepository(SandboxProviderRouteMapper mapper, SandboxProviderRouteEntityConverter converter, NativeMetadataContentCache cache) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.cache = cache;
    }

    private List<SandboxProviderRouteEntity> read(QueryWrapper<SandboxProviderRouteEntity> query, CacheDataScope scope) {
        if (cache == null) return mapper.selectNative(query, true);
        return cache.readAll(SandboxNativeMetadataDefinitions.PROVIDER_ROUTE, scope,
                () -> mapper.selectNative(query, true), () -> mapper.selectNative(query, false), mapper::selectExactContent);
    }

    @Override
    public Optional<SandboxProviderRoute> findGlobalRouteByCodeVersion(String code, int version) {
        return Optional.ofNullable(read(Wrappers.query(new SandboxProviderRouteEntity())
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .eq("code", requireText(code, "code"))
                        .eq("route_version", requirePositive(version, "version")), CacheDataScope.global()).stream().findFirst().orElse(null))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxProviderRoute> findAppRouteByCodeVersion(SandboxAppMetadataScope scope, String code, int version) {
        return Optional.ofNullable(read(Wrappers.query(new SandboxProviderRouteEntity())
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", Objects.requireNonNull(scope, "scope must not be null").appId())
                        .eq("code", requireText(code, "code"))
                        .eq("route_version", requirePositive(version, "version")), CacheDataScope.app(scope.appId())).stream().findFirst().orElse(null))
                .map(converter::toAggregate);
    }

    @Override
    public List<SandboxProviderRoute> listEnabledGlobalRoutes() {
        return read(Wrappers.query(new SandboxProviderRouteEntity())
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .eq("enabled", true)
                        .orderByAsc("code", "route_version"), CacheDataScope.global())
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public List<SandboxProviderRoute> listEnabledAppRoutes(SandboxAppMetadataScope scope) {
        return read(Wrappers.query(new SandboxProviderRouteEntity())
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", Objects.requireNonNull(scope, "scope must not be null").appId())
                        .eq("enabled", true)
                        .orderByAsc("code", "route_version"), CacheDataScope.app(scope.appId()))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public void insert(SandboxProviderRoute aggregate) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(aggregate, "aggregate must not be null")));
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
