package io.saasforge.iam.adapter.persistence.mybatis.app;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IamAppClientMapper extends BaseMapper<IamAppClientEntity> {

    @Select("""
            select client.id,
                   client.app_id,
                   app.app_code,
                   app.app_name,
                   app.status as app_status,
                   client.client_code,
                   client.client_name,
                   client.client_type,
                   client.status,
                   client.allowed_origins,
                   client.config_payload
            from sys_app_client client
            join sys_app app on app.id = client.app_id
            where client.client_code = #{clientCode}
            """)
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "app_code", property = "appCode"),
            @Result(column = "app_name", property = "appName"),
            @Result(column = "app_status", property = "appStatus"),
            @Result(column = "client_code", property = "clientCode"),
            @Result(column = "client_name", property = "clientName"),
            @Result(column = "client_type", property = "clientType"),
            @Result(column = "status", property = "status"),
            @Result(column = "allowed_origins", property = "allowedOrigins", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "config_payload", property = "configPayload", typeHandler = JsonbStringTypeHandler.class)
    })
    IamAppClientEntity selectByClientCode(@Param("clientCode") String clientCode);
}
