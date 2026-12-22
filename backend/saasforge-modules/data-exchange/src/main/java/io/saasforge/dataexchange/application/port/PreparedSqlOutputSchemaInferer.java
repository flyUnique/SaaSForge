package io.saasforge.dataexchange.application.port;

import java.util.List;

/** Runs the normal SQL compiler against a separately authorized preparation lease, which this method always closes. */
public interface PreparedSqlOutputSchemaInferer {
    List<SqlInferredOutputColumn> inferPrepared(SqlOutputSchemaInferenceRequest request, ExchangeDataSourceLease lease);
}
