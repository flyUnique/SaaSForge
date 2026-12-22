package io.saasforge.common.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.springframework.dao.OptimisticLockingFailureException;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.Objects;

public final class MybatisPlusRepositorySupport {

    private MybatisPlusRepositorySupport() {
    }

    public static <T> void upsertById(BaseMapper<T> mapper, T entity) {
        Objects.requireNonNull(mapper, "mapper must not be null");
        Objects.requireNonNull(entity, "entity must not be null");
        Serializable entityId = entityId(entity);
        if (entityId == null || mapper.selectById(entityId) == null) {
            mapper.insert(entity);
            return;
        }
        if (mapper.updateById(entity) == 0) {
            throw new OptimisticLockingFailureException("entity was modified or deleted concurrently");
        }
    }

    private static Serializable entityId(Object entity) {
        Class<?> type = entity.getClass();
        while (type != null && type != Object.class) {
            for (Field field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(TableId.class)) {
                    return readEntityId(field, entity);
                }
            }
            type = type.getSuperclass();
        }
        throw new IllegalArgumentException("entity must declare a @TableId field");
    }

    private static Serializable readEntityId(Field field, Object entity) {
        try {
            field.setAccessible(true);
            Object entityId = field.get(entity);
            if (entityId == null) {
                return null;
            }
            if (entityId instanceof Serializable serializable) {
                return serializable;
            }
            throw new IllegalArgumentException("entity id must be serializable");
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("cannot access entity id", exception);
        }
    }
}
