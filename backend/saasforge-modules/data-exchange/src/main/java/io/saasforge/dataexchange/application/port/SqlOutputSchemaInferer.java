package io.saasforge.dataexchange.application.port;

import java.util.List;

public interface SqlOutputSchemaInferer {

    List<SqlInferredOutputColumn> infer(SqlOutputSchemaInferenceRequest request);
}
