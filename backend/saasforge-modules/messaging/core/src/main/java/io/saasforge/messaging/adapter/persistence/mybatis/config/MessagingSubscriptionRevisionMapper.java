package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface MessagingSubscriptionRevisionMapper extends BaseMapper<MessagingSubscriptionRevisionEntity> {
}
