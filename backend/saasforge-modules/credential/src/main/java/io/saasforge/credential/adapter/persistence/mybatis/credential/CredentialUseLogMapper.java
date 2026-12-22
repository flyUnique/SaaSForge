package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface CredentialUseLogMapper extends BaseMapper<CredentialUseLogEntity> {
}
