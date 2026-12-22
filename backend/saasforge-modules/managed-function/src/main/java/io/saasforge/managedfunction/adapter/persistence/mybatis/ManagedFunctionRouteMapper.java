package io.saasforge.managedfunction.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ManagedFunctionRouteMapper extends BaseMapper<ManagedFunctionRouteEntity> {
}
