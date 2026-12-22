package io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePage;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.core.service.HttpProfileConflictException;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusHttpEndpointProfileRepository implements HttpEndpointProfileRepository {

    private final HttpEndpointProfileMapper mapper;
    private final HttpEndpointProfileEntityConverter converter;

    public MybatisPlusHttpEndpointProfileRepository(
            HttpEndpointProfileMapper mapper,
            HttpEndpointProfileEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(HttpEndpointProfile profile) {
        try {
            mapper.insert(converter.toEntity(profile));
        } catch (DuplicateKeyException duplicate) {
            if (HttpProfilePersistenceErrors.isCodeConflict(duplicate)) {
                throw new HttpProfileConflictException("HTTP_PROFILE_CODE_EXISTS");
            }
            throw duplicate;
        }
    }

    @Override
    public boolean updateIfVersionMatches(HttpEndpointProfile profile, long expectedVersionNo) {
        Objects.requireNonNull(profile, "profile must not be null");
        return mapper.update(
                converter.toEntity(profile),
                Wrappers.lambdaUpdate(HttpEndpointProfileEntity.class)
                        .eq(HttpEndpointProfileEntity::getAppId, profile.appId())
                        .eq(HttpEndpointProfileEntity::getTenantId, profile.tenantId())
                        .eq(HttpEndpointProfileEntity::getId, profile.id())
                        .eq(HttpEndpointProfileEntity::getVersionNo, expectedVersionNo)
        ) == 1;
    }

    @Override
    public Optional<HttpEndpointProfile> findById(Long appId, Long tenantId, Long profileId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(HttpEndpointProfileEntity.class)
                        .eq(HttpEndpointProfileEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(HttpEndpointProfileEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(HttpEndpointProfileEntity::getId, Objects.requireNonNull(profileId, "profileId must not be null"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<HttpEndpointProfile> findByIdForUpdate(Long appId, Long tenantId, Long profileId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("HTTP_PROFILE_TRANSACTION_REQUIRED");
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(HttpEndpointProfileEntity.class)
                .eq(HttpEndpointProfileEntity::getAppId, Objects.requireNonNull(appId))
                .eq(HttpEndpointProfileEntity::getTenantId, Objects.requireNonNull(tenantId))
                .eq(HttpEndpointProfileEntity::getId, Objects.requireNonNull(profileId)).last("FOR UPDATE"))).map(converter::toDomain);
    }

    @Override
    public Optional<HttpEndpointProfile> findByCode(Long appId, Long tenantId, String profileCode) {
        if (profileCode == null || profileCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(HttpEndpointProfileEntity.class)
                        .eq(HttpEndpointProfileEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(HttpEndpointProfileEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(HttpEndpointProfileEntity::getProfileCode, profileCode)))
                .map(converter::toDomain);
    }

    @Override
    public List<HttpEndpointProfile> findActive(Long appId, Long tenantId) {
        return mapper.selectList(Wrappers.lambdaQuery(HttpEndpointProfileEntity.class)
                        .eq(HttpEndpointProfileEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(HttpEndpointProfileEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(HttpEndpointProfileEntity::getStatus, HttpEndpointProfileStatus.ACTIVE.name())
                        .orderByAsc(HttpEndpointProfileEntity::getProfileCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public HttpEndpointProfilePage page(HttpEndpointProfilePageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        LambdaQueryWrapper<HttpEndpointProfileEntity> wrapper = Wrappers.lambdaQuery(HttpEndpointProfileEntity.class)
                .eq(HttpEndpointProfileEntity::getAppId, Objects.requireNonNull(query.appId(), "appId must not be null"))
                .eq(HttpEndpointProfileEntity::getTenantId, Objects.requireNonNull(query.tenantId(), "tenantId must not be null"));
        if (query.status() != null) {
            wrapper.eq(HttpEndpointProfileEntity::getStatus, query.status().name());
        }
        if (query.keyword() != null && !query.keyword().isBlank()) {
            wrapper.and(filter -> filter.like(HttpEndpointProfileEntity::getProfileCode, query.keyword())
                    .or().like(HttpEndpointProfileEntity::getProfileName, query.keyword()));
        }
        wrapper.orderByDesc(HttpEndpointProfileEntity::getUpdatedAt)
                .orderByDesc(HttpEndpointProfileEntity::getId);
        Page<HttpEndpointProfileEntity> page = mapper.selectPage(new Page<>(query.pageNo(), query.pageSize()), wrapper);
        return new HttpEndpointProfilePage(
                page.getRecords().stream().map(converter::toDomain).toList(),
                page.getTotal(),
                query.pageNo(),
                query.pageSize()
        );
    }
}
