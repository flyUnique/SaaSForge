package io.saasforge.dataexchange.application.port;

import java.util.List;
import java.util.Map;

/**
 * Optional row-buffer boundary invoked by an SQL executor before retaining a result row.
 */
public interface SqlResultReadGuard {

    void validateColumns(List<String> columnNames);

    Map<String, Object> validateAndNormalizeRow(Map<String, Object> row);
}
