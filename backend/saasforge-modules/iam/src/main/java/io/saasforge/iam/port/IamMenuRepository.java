package io.saasforge.iam.port;

import io.saasforge.iam.core.menu.IamMenu;

import java.util.List;

public interface IamMenuRepository {

    void save(IamMenu menu);

    List<IamMenu> findActiveMenus(Long appId, Long tenantId);
}
