package io.saasforge.common.id;

import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;

public final class MybatisPlusIdGenerator {

    private MybatisPlusIdGenerator() {
    }

    public static Long nextId() {
        return DefaultIdentifierGenerator.getInstance().nextId(null);
    }
}
