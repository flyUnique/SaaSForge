package io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface HttpEndpointProfileMapper extends BaseMapper<HttpEndpointProfileEntity> {
}
