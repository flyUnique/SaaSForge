package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import java.util.Optional;
import java.util.function.Function;

/** Scoped operations shared only by the three messaging configuration aggregates. */
final class MessagingConfigurationStore<E extends MessagingOwnedEntity, D> {
    private final BaseMapper<E> mapper;
    private final Function<E,D> decode;
    MessagingConfigurationStore(BaseMapper<E> mapper, Function<E,D> decode) {
        this.mapper = mapper;
        this.decode = decode;
    }
    static <T> QueryWrapper<T> owned(MetadataOwner owner) {
        MessagingConfigValues.owner(owner);
        return owner.scope() == MetadataScope.GLOBAL
                ? new QueryWrapper<T>().eq("scope", "GLOBAL").isNull("app_id")
                : new QueryWrapper<T>().eq("scope", "APP").eq("app_id", owner.appId());
    }
    Optional<D> find(MetadataOwner owner, Long id, boolean lock) {
        var query = MessagingConfigurationStore.<E>owned(owner).eq("id", MessagingConfigValues.id(id));
        if (lock) query.last("FOR UPDATE");
        return Optional.ofNullable(mapper.selectOne(query)).map(decode);
    }
    Optional<D> findByCode(MetadataOwner owner, String code) {
        return Optional.ofNullable(mapper.selectOne(MessagingConfigurationStore.<E>owned(owner).eq("code", code))).map(decode);
    }
    boolean update(MetadataOwner owner, E row, long expectedVersion) {
        return mapper.update(row, MessagingConfigurationStore.<E>owned(owner).eq("id", row.getId()).eq("version_no", expectedVersion)) == 1;
    }
    MessagingPage<D> heads(MetadataOwner owner, MessagingConfigurationQuery query) {
        var filter = MessagingConfigurationStore.<E>owned(owner);
        if (query.status() != null) filter.eq("status", query.status().name());
        if (query.keyword() != null && !query.keyword().isBlank()) {
            filter.and(part -> part.like("code",query.keyword()).or().like("name",query.keyword()));
        }
        return page(filter,query.pageNo(),query.pageSize(),"updated_at","id");
    }
    MessagingPage<D> revisions(MetadataOwner owner, String parentColumn, Long id, int pageNo, int pageSize) {
        return page(MessagingConfigurationStore.<E>owned(owner).eq(parentColumn,MessagingConfigValues.id(id)),pageNo,pageSize,"revision_no","id");
    }
    MessagingPage<D> page(QueryWrapper<E> query, int pageNo, int pageSize, String order, String tie) {
        if (pageNo<1 || pageSize<1 || pageSize>100) throw new IllegalArgumentException("invalid page");
        long total = mapper.selectCount(query);
        query.orderByDesc(order,tie).last("LIMIT " + pageSize + " OFFSET " + ((long)(pageNo-1)*pageSize));
        return new MessagingPage<>(mapper.selectList(query).stream().map(decode).toList(),total,pageNo,pageSize);
    }
    static boolean wasActivated(MessagingConfigurationActionMapper actions, MetadataOwner owner, String kind, Long id, Long revision) {
        return actions.selectCount(MessagingConfigurationStore.<MessagingConfigurationActionEntity>owned(owner)
                .eq("resource_kind",kind).eq("resource_id",MessagingConfigValues.id(id)).eq("action","ACTIVATE")
                .eq("after_revision_id",MessagingConfigValues.id(revision)))>0;
    }
}
