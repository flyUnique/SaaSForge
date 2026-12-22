package io.saasforge.common.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusRepositorySupportTest {

    @Test
    void insertsNewEntityWithoutFirstAttemptingAnUpdate() {
        BaseMapper<Object> mapper = mapper();
        TestEntity entity = new TestEntity(1001L);
        when(mapper.selectById(entity.id)).thenReturn(null);

        MybatisPlusRepositorySupport.upsertById(mapper, entity);

        InOrder inOrder = inOrder(mapper);
        inOrder.verify(mapper).selectById(entity.id);
        inOrder.verify(mapper).insert(entity);
        verify(mapper, never()).updateById(entity);
    }

    @Test
    void insertsEntityWithAnUnassignedIdWithoutCheckingForAnExistingRow() {
        BaseMapper<Object> mapper = mapper();
        TestEntity entity = new TestEntity(null);

        MybatisPlusRepositorySupport.upsertById(mapper, entity);

        verify(mapper).insert(entity);
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void updatesExistingEntityWithoutInserting() {
        BaseMapper<Object> mapper = mapper();
        TestEntity entity = new TestEntity(1001L);
        when(mapper.selectById(entity.id)).thenReturn(new TestEntity(entity.id));
        when(mapper.updateById(entity)).thenReturn(1);

        MybatisPlusRepositorySupport.upsertById(mapper, entity);

        verify(mapper).selectById(entity.id);
        verify(mapper).updateById(entity);
        verify(mapper, never()).insert(entity);
    }

    @Test
    void doesNotInsertWhenAnExistingEntityUpdateIsStale() {
        BaseMapper<Object> mapper = mapper();
        TestEntity entity = new TestEntity(1001L);
        when(mapper.selectById(entity.id)).thenReturn(new TestEntity(entity.id));
        when(mapper.updateById(entity)).thenReturn(0);

        assertThatThrownBy(() -> MybatisPlusRepositorySupport.upsertById(mapper, entity))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(mapper).selectById(entity.id);
        verify(mapper).updateById(entity);
        verify(mapper, never()).insert(entity);
    }

    @Test
    void rejectsNullArguments() {
        BaseMapper<Object> mapper = mapper();

        assertThatThrownBy(() -> MybatisPlusRepositorySupport.upsertById(null, new Object()))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("mapper must not be null");
        assertThatThrownBy(() -> MybatisPlusRepositorySupport.upsertById(mapper, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("entity must not be null");
    }

    @SuppressWarnings("unchecked")
    private static BaseMapper<Object> mapper() {
        return mock(BaseMapper.class);
    }

    private static final class TestEntity {

        @TableId(type = IdType.INPUT)
        private final Long id;

        private TestEntity(Long id) {
            this.id = id;
        }
    }
}
