package io.saasforge.common.persistence.mybatis;

import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JsonbStringTypeHandlerTest {

    @Test
    void bindsJsonStringAsPostgresqlOtherType() throws SQLException {
        PreparedStatement statement = mock(PreparedStatement.class);

        new JsonbStringTypeHandler().setNonNullParameter(statement, 1, "{\"name\":\"task\"}", JdbcType.OTHER);

        verify(statement).setObject(1, "{\"name\":\"task\"}", Types.OTHER);
    }

    @Test
    void readsJsonStringFromResultSet() throws SQLException {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("payload")).thenReturn("{\"ok\":true}");

        String result = new JsonbStringTypeHandler().getNullableResult(resultSet, "payload");

        assertThat(result).isEqualTo("{\"ok\":true}");
    }
}
