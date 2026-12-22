package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.runtime.function.AbstractFunction;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;

import java.util.Map;

public final class AviatorExistsFunction extends AbstractFunction {
    @Override
    public String getName() {
        return "exists";
    }

    @Override
    public AviatorObject call(Map<String, Object> environment, AviatorObject value) {
        return AviatorBoolean.valueOf(value.getValue(environment) != null);
    }
}
