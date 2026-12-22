import type { IamPermission } from '../../shared/api/iamApi';

export type PermissionNode = {
  key: string;
  permissionCode: string;
  permission?: IamPermission;
  children?: PermissionNode[];
};

/** Keep the input order. A valid permission can also be the parent of other codes. */
export function permissionTree(permissions: IamPermission[]) {
  const roots: PermissionNode[] = [];
  const nodes = new Map<string, PermissionNode>();
  const groups: string[] = [];
  for (const permission of permissions) {
    let parent: PermissionNode | undefined;
    let code = '';
    for (const segment of permission.permissionCode.split(':').filter(Boolean)) {
      code = code ? `${code}:${segment}` : segment;
      let node = nodes.get(code);
      if (!node) {
        node = { key: code, permissionCode: code };
        nodes.set(code, node);
        if (parent) {
          if (!parent.children) {
            parent.children = [];
            groups.push(parent.key);
          }
          parent.children.push(node);
        } else {
          roots.push(node);
        }
      }
      parent = node;
    }
    if (parent) parent.permission = permission;
  }
  return { roots, groups };
}
