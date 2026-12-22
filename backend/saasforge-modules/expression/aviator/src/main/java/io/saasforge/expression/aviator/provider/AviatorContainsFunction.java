package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.runtime.function.AbstractFunction;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;

import java.util.Map;

public final class AviatorContainsFunction extends AbstractFunction {
    @Override
    public String getName() {
        return "contains";
    }

    @Override
    public AviatorObject call(
            Map<String, Object> environment,
            AviatorObject text,
            AviatorObject fragment) {
        Object textValue = text.getValue(environment);
        Object fragmentValue = fragment.getValue(environment);
        if (!(textValue instanceof String value) || !(fragmentValue instanceof String part)) {
            throw new IllegalArgumentException("contains requires strings");
        }
        return AviatorBoolean.valueOf(value.contains(part));
    }
}
