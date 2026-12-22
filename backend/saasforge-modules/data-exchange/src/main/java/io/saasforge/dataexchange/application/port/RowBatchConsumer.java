package io.saasforge.dataexchange.application.port;

import java.util.List;
import java.util.Map;

@FunctionalInterface
public interface RowBatchConsumer {

    void accept(List<Map<String, Object>> rows);
}
