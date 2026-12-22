package io.saasforge.reporting.application.execution;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.common.BiDatasetRowLimitException;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLTransientConnectionException;
import java.util.Optional;

final class ReportBiFailureClassifier {

    private ReportBiFailureClassifier() {
    }

    static Optional<String> classify(Throwable failure) {
        Throwable current = failure;
        int depth = 0;
        while (current != null && depth++ < 16) {
            Optional<String> code = classifyOne(current);
            if (code.isPresent()) {
                return code;
            }
            current = current.getCause();
        }
        return Optional.empty();
    }

    private static Optional<String> classifyOne(Throwable failure) {
        if (failure instanceof BiDatasetRowLimitException) {
            return Optional.of("REPORT_DATASET_ROW_LIMIT");
        }
        if (failure instanceof BiRuntimeException biFailure) {
            return switch (biFailure.code()) {
                case "BI_QUERY_TIMEOUT" -> Optional.of("REPORT_BI_TIMEOUT");
                case "BI_QUERY_UNAVAILABLE", "BI_DEPENDENCY_UNAVAILABLE",
                     "BI_PERSISTENCE_UNAVAILABLE", "BI_PREVIEW_UNAVAILABLE" ->
                        Optional.of("REPORT_BI_UNAVAILABLE");
                default -> Optional.empty();
            };
        }
        if (failure instanceof SocketTimeoutException) {
            return Optional.of("REPORT_BI_TIMEOUT");
        }
        if (failure instanceof ConnectException
                || failure instanceof NoRouteToHostException
                || failure instanceof UnknownHostException
                || failure instanceof SocketException
                || failure instanceof SQLTransientConnectionException) {
            return Optional.of("REPORT_BI_CONNECTIVITY");
        }
        return Optional.empty();
    }
}
