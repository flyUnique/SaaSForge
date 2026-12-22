package io.saasforge.managedfunction.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.managedfunction.application.ManagedFunctionRouteConflictException;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisManagedFunctionRouteRepository implements ManagedFunctionRouteRepository {

    private final ManagedFunctionRouteMapper routeMapper;
    private final ManagedFunctionRouteTargetMapper targetMapper;
    private final ManagedFunctionRouteEntityConverter converter;
    private final TransactionOperations transactions;
    private final Clock clock;

    public MybatisManagedFunctionRouteRepository(
            ManagedFunctionRouteMapper routeMapper,
            ManagedFunctionRouteTargetMapper targetMapper,
            TransactionOperations transactions,
            Clock clock
    ) {
        this.routeMapper = Objects.requireNonNull(routeMapper, "routeMapper must not be null");
        this.targetMapper = Objects.requireNonNull(targetMapper, "targetMapper must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.converter = new ManagedFunctionRouteEntityConverter();
    }

    @Override
    public Optional<ManagedFunctionRouteView> findByAppIdAndFunctionCode(long appId, String functionCode) {
        String validatedFunctionCode = requireFunctionCode(functionCode);
        return routeMapper.selectList(
                        Wrappers.lambdaQuery(ManagedFunctionRouteEntity.class)
                                .eq(ManagedFunctionRouteEntity::getFunctionCode, validatedFunctionCode)
                                .and(wrapper -> wrapper
                                        .eq(ManagedFunctionRouteEntity::getMetadataScope,
                                                MetadataScope.GLOBAL.name())
                                        .or(appWrapper -> appWrapper
                                                .eq(ManagedFunctionRouteEntity::getMetadataScope,
                                                        MetadataScope.APP.name())
                                                .eq(ManagedFunctionRouteEntity::getAppId, appId)))
                )
                .stream()
                .sorted(Comparator.comparingInt(MybatisManagedFunctionRouteRepository::scopePriority))
                .findFirst()
                .map(this::toView);
    }

    @Override
    public List<ManagedFunctionRouteView> listByAppId(long appId) {
        List<ManagedFunctionRouteView> routes = routeMapper.selectList(
                        Wrappers.lambdaQuery(ManagedFunctionRouteEntity.class)
                                .and(wrapper -> wrapper
                                        .eq(ManagedFunctionRouteEntity::getMetadataScope,
                                                MetadataScope.GLOBAL.name())
                                        .or(appWrapper -> appWrapper
                                                .eq(ManagedFunctionRouteEntity::getMetadataScope,
                                                        MetadataScope.APP.name())
                                                .eq(ManagedFunctionRouteEntity::getAppId, appId)))
                )
                .stream()
                .sorted(Comparator
                        .comparing(ManagedFunctionRouteEntity::getFunctionCode)
                        .thenComparingInt(MybatisManagedFunctionRouteRepository::scopePriority))
                .map(this::toView)
                .toList();
        Map<String, ManagedFunctionRouteView> effective = new LinkedHashMap<>();
        for (ManagedFunctionRouteView route : routes) {
            effective.putIfAbsent(route.functionCode(), route);
        }
        return List.copyOf(effective.values());
    }

    @Override
    public ManagedFunctionRouteView insertIfAbsent(ManagedFunctionRouteView route, Long actorUserId) {
        Objects.requireNonNull(route, "route must not be null");
        try {
            return Objects.requireNonNull(transactions.execute(status -> insert(route, actorUserId)));
        } catch (DuplicateKeyException exception) {
            return findByScopeAndFunctionCode(route.scope(), route.appId(), route.functionCode())
                    .orElseThrow(() -> exception);
        }
    }

    @Override
    public ManagedFunctionRouteView replace(
            ManagedFunctionRouteView route,
            MetadataScope currentScope,
            Long currentAppId,
            String currentFunctionCode,
            long expectedVersionNo,
            Long actorUserId
    ) {
        Objects.requireNonNull(route, "route must not be null");
        Objects.requireNonNull(currentScope, "currentScope must not be null");
        String validatedCurrentCode = requireFunctionCode(currentFunctionCode);
        return Objects.requireNonNull(transactions.execute(status ->
                replaceInTransaction(
                        route,
                        currentScope,
                        currentAppId,
                        validatedCurrentCode,
                        expectedVersionNo,
                        actorUserId
                )));
    }

    @Override
    public void delete(
            MetadataScope scope,
            Long appId,
            String functionCode,
            long expectedVersionNo
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        String validatedFunctionCode = requireFunctionCode(functionCode);
        Boolean deleted = transactions.execute(status -> {
            ManagedFunctionRouteEntity existing = routeMapper.selectOne(
                    scopedQuery(scope, appId)
                            .eq(ManagedFunctionRouteEntity::getFunctionCode, validatedFunctionCode)
                            .eq(ManagedFunctionRouteEntity::getVersionNo, expectedVersionNo)
                            .last("for update")
            );
            if (existing == null) {
                throw new ManagedFunctionRouteConflictException(validatedFunctionCode);
            }
            targetMapper.delete(Wrappers.lambdaQuery(ManagedFunctionRouteTargetEntity.class)
                    .eq(ManagedFunctionRouteTargetEntity::getRouteId, existing.getId()));
            int removed = routeMapper.delete(
                    scopedQuery(scope, appId)
                            .eq(ManagedFunctionRouteEntity::getId, existing.getId())
                            .eq(ManagedFunctionRouteEntity::getFunctionCode, validatedFunctionCode)
                            .eq(ManagedFunctionRouteEntity::getVersionNo, expectedVersionNo)
            );
            if (removed != 1) {
                throw new ManagedFunctionRouteConflictException(validatedFunctionCode);
            }
            return Boolean.TRUE;
        });
        Objects.requireNonNull(deleted);
    }

    private ManagedFunctionRouteView insert(ManagedFunctionRouteView route, Long actorUserId) {
        Instant now = clock.instant();
        ManagedFunctionRouteEntity entity = converter.toRouteEntity(route, actorUserId, now);
        routeMapper.insert(entity);
        insertTargets(route, entity.getId(), now);
        return toView(entity);
    }

    private ManagedFunctionRouteView replaceInTransaction(
            ManagedFunctionRouteView route,
            MetadataScope currentScope,
            Long currentAppId,
            String currentFunctionCode,
            long expectedVersionNo,
            Long actorUserId
    ) {
        String nextFunctionCode = requireFunctionCode(route.functionCode());
        String currentKey = routeKey(currentScope, currentAppId, currentFunctionCode);
        String nextKey = routeKey(route.scope(), route.appId(), nextFunctionCode);
        if (!currentKey.equals(nextKey)
                && routeExists(route.scope(), route.appId(), nextFunctionCode)) {
            throw new ManagedFunctionRouteConflictException(nextFunctionCode);
        }

        Instant now = clock.instant();
        ManagedFunctionRouteEntity update = new ManagedFunctionRouteEntity();
        update.setMetadataScope(route.scope().name());
        update.setAppId(route.appId());
        update.setFunctionCode(nextFunctionCode);
        update.setRouteConfigVersion(route.routeConfigVersion());
        update.setUpdatedAt(now);
        update.setUpdatedBy(actorUserId);
        update.setVersionNo(expectedVersionNo + 1);
        int updated = routeMapper.update(
                update,
                scopedUpdate(currentScope, currentAppId)
                        .eq(ManagedFunctionRouteEntity::getFunctionCode, currentFunctionCode)
                        .eq(ManagedFunctionRouteEntity::getVersionNo, expectedVersionNo)
        );
        if (updated != 1) {
            throw new ManagedFunctionRouteConflictException(currentFunctionCode);
        }

        ManagedFunctionRouteEntity persisted = routeMapper.selectOne(
                scopedQuery(route.scope(), route.appId())
                        .eq(ManagedFunctionRouteEntity::getFunctionCode, nextFunctionCode)
        );
        targetMapper.delete(Wrappers.lambdaQuery(ManagedFunctionRouteTargetEntity.class)
                .eq(ManagedFunctionRouteTargetEntity::getRouteId, persisted.getId()));
        insertTargets(route, persisted.getId(), now);
        return toView(persisted);
    }

    private void insertTargets(ManagedFunctionRouteView route, Long routeId, Instant now) {
        for (int index = 0; index < route.targets().size(); index++) {
            targetMapper.insert(converter.toTargetEntity(route.targets().get(index), routeId, index, now));
        }
    }

    private ManagedFunctionRouteView toView(ManagedFunctionRouteEntity route) {
        List<ManagedFunctionRouteTargetEntity> targets = targetMapper.selectList(
                Wrappers.lambdaQuery(ManagedFunctionRouteTargetEntity.class)
                        .eq(ManagedFunctionRouteTargetEntity::getRouteId, route.getId())
                        .orderByAsc(ManagedFunctionRouteTargetEntity::getSortNo)
                        .orderByAsc(ManagedFunctionRouteTargetEntity::getId)
        );
        return converter.toView(route, targets);
    }

    private boolean routeExists(
            MetadataScope scope,
            Long appId,
            String functionCode
    ) {
        return routeMapper.selectCount(
                scopedQuery(scope, appId)
                        .eq(ManagedFunctionRouteEntity::getFunctionCode, requireFunctionCode(functionCode))
        ) > 0;
    }

    private Optional<ManagedFunctionRouteView> findByScopeAndFunctionCode(
            MetadataScope scope,
            Long appId,
            String functionCode
    ) {
        return Optional.ofNullable(routeMapper.selectOne(
                        scopedQuery(scope, appId)
                                .eq(ManagedFunctionRouteEntity::getFunctionCode, requireFunctionCode(functionCode))
                ))
                .map(this::toView);
    }

    private static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ManagedFunctionRouteEntity>
    scopedQuery(MetadataScope scope, Long appId) {
        var wrapper = Wrappers.lambdaQuery(ManagedFunctionRouteEntity.class)
                .eq(ManagedFunctionRouteEntity::getMetadataScope, scope.name());
        if (scope == MetadataScope.GLOBAL) {
            return wrapper.isNull(ManagedFunctionRouteEntity::getAppId);
        }
        if (appId == null) {
            throw new IllegalArgumentException("app scoped managed function route must have appId");
        }
        return wrapper.eq(ManagedFunctionRouteEntity::getAppId, appId);
    }

    private static com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ManagedFunctionRouteEntity>
    scopedUpdate(MetadataScope scope, Long appId) {
        var wrapper = Wrappers.lambdaUpdate(ManagedFunctionRouteEntity.class)
                .eq(ManagedFunctionRouteEntity::getMetadataScope, scope.name());
        if (scope == MetadataScope.GLOBAL) {
            return wrapper.isNull(ManagedFunctionRouteEntity::getAppId);
        }
        if (appId == null) {
            throw new IllegalArgumentException("app scoped managed function route must have appId");
        }
        return wrapper.eq(ManagedFunctionRouteEntity::getAppId, appId);
    }

    private static String routeKey(
            MetadataScope scope,
            Long appId,
            String functionCode
    ) {
        if (scope == MetadataScope.GLOBAL) {
            return scope.name() + "\0" + requireFunctionCode(functionCode);
        }
        if (appId == null) {
            throw new IllegalArgumentException("app scoped managed function route must have appId");
        }
        return scope.name() + "\0" + appId + "\0" + requireFunctionCode(functionCode);
    }

    private static int scopePriority(ManagedFunctionRouteEntity route) {
        return MetadataScope.GLOBAL.name().equals(route.getMetadataScope()) ? 0 : 1;
    }

    private static String requireFunctionCode(String functionCode) {
        if (functionCode == null || functionCode.isBlank()) {
            throw new IllegalArgumentException("functionCode must not be blank");
        }
        return functionCode;
    }
}
