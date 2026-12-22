package io.saasforge.app.db;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobEntity;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleDataScopeEntity;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRolePermissionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamUserRoleEntity;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyEntity;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyPermissionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.menu.IamMenuEntity;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberEntity;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgUnitEntity;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamPositionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleEntity;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeEntity;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantEntity;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamUserTenantEntity;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntity;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeRunEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntity;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MybatisPlusIdStrategyTest {

    private static final List<Class<?>> ENTITY_TYPES = List.of(
            AsyncJobEntity.class,
            IamRoleDataScopeEntity.class,
            IamRolePermissionEntity.class,
            IamUserRoleEntity.class,
            IamApiKeyEntity.class,
            IamApiKeyPermissionEntity.class,
            IamMenuEntity.class,
            IamOrgMemberEntity.class,
            IamOrgUnitEntity.class,
            IamPositionEntity.class,
            IamPermissionEntity.class,
            IamRoleEntity.class,
            IamDataScopeEntity.class,
            IamTenantEntity.class,
            IamUserTenantEntity.class,
            IamUserEntity.class,
            MessageTemplateEntity.class,
            MessageEventRuleEntity.class,
            MessageRequestEntity.class,
            MessageDeliveryEntity.class,
            InboxMessageEntity.class,
            MessageChannelAccountEntity.class,
            WorkflowInstanceEntity.class,
            WorkflowNodeRunEntity.class,
            WorkflowTemplateEntity.class
    );

    @Test
    void allPersistentEntitiesUseMybatisPlusAssignId() {
        for (Class<?> entityType : ENTITY_TYPES) {
            Field idField = tableIdField(entityType);
            TableId tableId = idField.getAnnotation(TableId.class);

            assertThat(tableId.type())
                    .as(entityType.getSimpleName() + "." + idField.getName())
                    .isEqualTo(IdType.ASSIGN_ID);
            assertThat(idField.getType())
                    .as(entityType.getSimpleName() + "." + idField.getName())
                    .isEqualTo(Long.class);
        }
    }

    private static Field tableIdField(Class<?> entityType) {
        for (Field field : entityType.getDeclaredFields()) {
            if (field.isAnnotationPresent(TableId.class)) {
                return field;
            }
        }
        throw new AssertionError(entityType.getName() + " has no @TableId field");
    }
}
