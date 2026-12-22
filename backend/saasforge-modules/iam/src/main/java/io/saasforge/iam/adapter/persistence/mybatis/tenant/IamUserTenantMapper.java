package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IamUserTenantMapper extends BaseMapper<IamUserTenantEntity> {
}
