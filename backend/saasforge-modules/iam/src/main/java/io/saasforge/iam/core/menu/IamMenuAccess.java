package io.saasforge.iam.core.menu;

import java.util.List;
import java.util.Objects;

public record IamMenuAccess(
        List<IamMenuNode> menus,
        List<IamMenuRoute> routes
) {
    public IamMenuAccess {
        menus = List.copyOf(Objects.requireNonNull(menus, "menus must not be null"));
        routes = List.copyOf(Objects.requireNonNull(routes, "routes must not be null"));
    }
}
