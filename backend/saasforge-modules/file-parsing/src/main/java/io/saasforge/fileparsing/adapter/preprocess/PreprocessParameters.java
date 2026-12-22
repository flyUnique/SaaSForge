package io.saasforge.fileparsing.adapter.preprocess;

import java.util.Map;
import java.util.Set;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;

public final class PreprocessParameters {
    private PreprocessParameters() { }
    static long number(Map<String, Object> values, String name, long fallback, long maximum) {
        Object value = values.getOrDefault(name, fallback);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() != number.longValue()
                || number.longValue() < 1 || number.longValue() > maximum)
            throw new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BUDGET", null);
        return number.longValue();
    }
    public static long ceiling(Map<String,Object> values,String name,long maximum) {
        if(maximum<1)throw new IllegalArgumentException("FILE_PARSE_PREPROCESS_POLICY_INVALID");
        Object value=values.get(name);if(value==null)return maximum;
        long actual=new java.math.BigDecimal(value.toString()).longValueExact();
        if(actual<1)throw new IllegalArgumentException("FILE_PARSE_PREPROCESS_POLICY_INVALID");return Math.min(maximum,actual);
    }
    public static void tighten(Map<String,Object> values,String name,long maximum) {
        long actual=ceiling(values,name,maximum);values.put(name,actual<=Integer.MAX_VALUE?(Object)(int)actual:actual);
    }
    public static int index(tools.jackson.databind.JsonNode value,int minimum,int maximum) {
        if(!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<minimum || value.intValue()>maximum)
            throw new IllegalArgumentException("FILE_PARSE_PREPROCESS_POLICY_INVALID");
        return value.intValue();
    }
    static void keys(Map<String, Object> values, String... names) {
        if (!Set.of(names).containsAll(values.keySet())) throw new IllegalArgumentException("unknown preprocessing parameter");
    }
}
