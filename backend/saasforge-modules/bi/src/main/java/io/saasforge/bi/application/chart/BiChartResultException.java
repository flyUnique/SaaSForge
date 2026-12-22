package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.common.BiRuntimeException;

public final class BiChartResultException extends BiRuntimeException {

    public BiChartResultException(String code, String message) {
        super(code, message);
    }
}
