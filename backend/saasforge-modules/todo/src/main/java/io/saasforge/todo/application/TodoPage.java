package io.saasforge.todo.application;

import io.saasforge.todo.domain.TodoItem;

import java.util.List;

public record TodoPage(List<TodoItem> items, long total) {
    public TodoPage {
        items = List.copyOf(items);
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
