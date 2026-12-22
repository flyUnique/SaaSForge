package io.saasforge.iam.adapter.persistence.mybatis.menu;

import io.saasforge.iam.core.menu.IamMenu;
import io.saasforge.iam.core.menu.IamMenuStatus;
import io.saasforge.iam.core.menu.IamMenuType;

import java.util.Objects;

public class IamMenuEntityConverter {

    public IamMenuEntity toEntity(IamMenu menu) {
        Objects.requireNonNull(menu, "menu must not be null");
        IamMenuEntity entity = new IamMenuEntity();
        entity.setId(menu.menuId());
        entity.setTenantId(menu.tenantId());
        entity.setAppId(menu.appId());
        entity.setParentId(menu.parentId());
        entity.setMenuCode(menu.menuCode());
        entity.setMenuName(menu.menuName());
        entity.setMenuType(menu.menuType().name());
        entity.setPermissionCode(menu.permissionCode());
        entity.setRoutePath(menu.routePath());
        entity.setComponentPath(menu.componentPath());
        entity.setRedirectPath(menu.redirectPath());
        entity.setIcon(menu.icon());
        entity.setSortNo(menu.sortNo());
        entity.setVisible(menu.visible());
        entity.setKeepAlive(menu.keepAlive());
        entity.setExternalUrl(menu.externalUrl());
        entity.setStatus(menu.status().name());
        entity.setCreatedAt(menu.createdAt());
        entity.setUpdatedAt(menu.updatedAt());
        return entity;
    }

    public IamMenu toDomain(IamMenuEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamMenu(
                entity.getTenantId(),
                entity.getAppId(),
                entity.getId(),
                entity.getParentId(),
                entity.getMenuCode(),
                entity.getMenuName(),
                IamMenuType.valueOf(entity.getMenuType()),
                entity.getPermissionCode(),
                entity.getRoutePath(),
                entity.getComponentPath(),
                entity.getRedirectPath(),
                entity.getIcon(),
                entity.getSortNo(),
                entity.isVisible(),
                entity.isKeepAlive(),
                entity.getExternalUrl(),
                IamMenuStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
