package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface OAuthClientRegistrationMapper extends BaseMapper<OAuthClientRegistrationEntity> {
}
