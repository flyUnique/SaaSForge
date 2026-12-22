package io.saasforge.iam.core.directory;

import java.util.List;

public record DirectoryPage(int pageNo, int pageSize, long total, List<DirectoryUserSnapshot> users) {
    public DirectoryPage {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100 || total < 0) {
            throw new IllegalArgumentException("Directory pagination is invalid");
        }
        users = List.copyOf(users);
        if (users.size() > pageSize || users.size() > total) {
            throw new IllegalArgumentException("Directory page exceeds declared counts");
        }
    }
}
