package io.saasforge.iam.adapter.persistence.mybatis.menu;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.core.menu.IamMenu;
import io.saasforge.iam.port.IamMenuRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class MybatisPlusIamMenuRepository implements IamMenuRepository {

    private final IamMenuMapper mapper;
    private final IamMenuEntityConverter converter;

    public MybatisPlusIamMenuRepository(IamMenuMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = new IamMenuEntityConverter();
    }

    @Override
    public void save(IamMenu menu) {
        MybatisPlusRepositorySupport.upsertById(mapper, converter.toEntity(menu));
    }

    @Override
    public List<IamMenu> findActiveMenus(Long appId, Long tenantId) {
        if (appId == null || tenantId == null) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(IamMenuEntity.class)
                        .eq(IamMenuEntity::getAppId, appId)
                        .and(query -> query.isNull(IamMenuEntity::getTenantId)
                                .or()
                                .eq(IamMenuEntity::getTenantId, tenantId))
                        .eq(IamMenuEntity::getStatus, "ACTIVE"))
                .stream()
                .map(converter::toDomain)
                .sorted(Comparator.comparingInt(IamMenu::sortNo).thenComparing(IamMenu::menuCode))
                .toList();
    }
}
