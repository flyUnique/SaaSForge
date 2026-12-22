package io.saasforge.iam.core.menu;

public record IamMenuRoute(
        String routePath,
        String componentPath,
        String permissionCode,
        boolean keepAlive
) {
    public IamMenuRoute {
        if (routePath == null || routePath.isBlank()) {
            throw new IllegalArgumentException("routePath must not be blank");
        }
        if (componentPath == null || componentPath.isBlank()) {
            throw new IllegalArgumentException("componentPath must not be blank");
        }
    }

    public static IamMenuRoute from(IamMenu menu) {
        return new IamMenuRoute(menu.routePath(), menu.componentPath(), menu.permissionCode(), menu.keepAlive());
    }
}
