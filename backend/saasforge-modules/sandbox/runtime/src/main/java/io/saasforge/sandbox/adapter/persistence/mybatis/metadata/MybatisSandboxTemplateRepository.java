package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;


import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxTemplateRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxTemplateRepository implements SandboxTemplateRepository {

    private final NativeMetadataContentCache cache;
    private final SandboxTemplateMapper mapper;
    private final SandboxTemplateEntityConverter converter;

    public MybatisSandboxTemplateRepository(SandboxTemplateMapper mapper, SandboxTemplateEntityConverter converter) {
        this(mapper, converter, null);
    }

    public MybatisSandboxTemplateRepository(SandboxTemplateMapper mapper, SandboxTemplateEntityConverter converter, NativeMetadataContentCache cache) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.cache = cache;
    }

    private List<SandboxTemplateEntity> read(QueryWrapper<SandboxTemplateEntity> query, CacheDataScope scope) {
        if (cache == null) return mapper.selectNative(query, true);
        return cache.readAll(SandboxNativeMetadataDefinitions.TEMPLATE, scope,
                () -> mapper.selectNative(query, true), () -> mapper.selectNative(query, false), mapper::selectExactContent);
    }

    @Override
    public Optional<SandboxTemplate> findGlobalTemplateByCodeVersion(String code, int version) {
        return Optional.ofNullable(read(Wrappers.query(new SandboxTemplateEntity())
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .eq("code", requireText(code, "code"))
                        .eq("template_version", requirePositive(version, "version")), CacheDataScope.global()).stream().findFirst().orElse(null))
                .map(converter::toAggregate);
    }

    @Override
    public Optional<SandboxTemplate> findAppTemplateByCodeVersion(
            SandboxAppMetadataScope scope,
            String code,
            int version
    ) {
        return Optional.ofNullable(read(Wrappers.query(new SandboxTemplateEntity())
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", Objects.requireNonNull(scope, "scope must not be null").appId())
                        .eq("code", requireText(code, "code"))
                        .eq("template_version", requirePositive(version, "version")), CacheDataScope.app(scope.appId())).stream().findFirst().orElse(null))
                .map(converter::toAggregate);
    }

    @Override
    public List<SandboxTemplate> listEnabledGlobalTemplates() {
        return read(Wrappers.query(new SandboxTemplateEntity())
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .eq("enabled", true)
                        .orderByAsc("code", "template_version"), CacheDataScope.global())
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public List<SandboxTemplate> listEnabledAppTemplates(SandboxAppMetadataScope scope) {
        return read(Wrappers.query(new SandboxTemplateEntity())
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", Objects.requireNonNull(scope, "scope must not be null").appId())
                        .eq("enabled", true)
                        .orderByAsc("code", "template_version"), CacheDataScope.app(scope.appId()))
                .stream()
                .map(converter::toAggregate)
                .toList();
    }

    @Override
    public void insert(SandboxTemplate aggregate) {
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
