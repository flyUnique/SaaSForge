package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.SecurityContext;

import java.util.List;

public interface BoundSqlOutputSchemaInferer {

    List<SqlInferredOutputColumn> infer(
            SecurityContext context,
            String sql,
            QueryDataScope dataScope,
            ExchangeDataSourceVersion dataSourceVersion,
            Long configRevisionId
    );
}
