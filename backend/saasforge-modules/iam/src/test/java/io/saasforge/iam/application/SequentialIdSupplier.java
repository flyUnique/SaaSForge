package io.saasforge.iam.application;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import java.util.function.Supplier;

final class SequentialIdSupplier implements Supplier<Long> {

    private final Queue<Long> ids;

    SequentialIdSupplier(Long... ids) {
        this.ids = new ArrayDeque<>(Arrays.asList(ids));
    }

    @Override
    public Long get() {
        return ids.remove();
    }
}
