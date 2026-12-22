package io.saasforge.iam.adapter.persistence.mybatis.app;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IamAppMapper extends BaseMapper<IamAppEntity> {

    @Select("select id from sys_app order by id asc")
    List<Long> findRetentionAppIds();
}
