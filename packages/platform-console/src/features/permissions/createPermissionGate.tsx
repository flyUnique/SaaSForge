import { Tooltip } from 'antd';
import { Children, cloneElement, Fragment, isValidElement, type ReactNode } from 'react';
import type { PermissionRequirement } from './permissionTypes';

type GateProps = PermissionRequirement & {
  children: ReactNode | ((allowed: boolean) => ReactNode);
};

// Siblings and fragments are separate controls. Preserve their keys and disabled semantics.
function disabledControls(children: ReactNode): ReactNode {
  return Children.map(children, child => {
    if (!isValidElement<{ disabled?: boolean; children?: ReactNode }>(child)) return child;
    if (child.type === Fragment) return cloneElement(child, {}, disabledControls(child.props.children));
    return cloneElement(child, { disabled: true });
  });
}

/** The host and the platform use their own authenticated context. */
export function createPermissionGate(useAccess: (requirement: PermissionRequirement) => boolean) {
  return function PermissionGate({ permissions, mode = 'any', fallback = 'hide', children }: GateProps) {
    const allowed = useAccess({ permissions, mode });
    if (typeof children === 'function') return <>{children(allowed)}</>;
    if (allowed) return <>{children}</>;
    if (fallback === 'disabled') return <>{disabledControls(children)}</>;
    if (fallback === 'tooltip') {
      return <Tooltip title="无权限操作" trigger={['hover', 'focus']}>
        <span tabIndex={0} aria-disabled="true">{disabledControls(children)}</span>
      </Tooltip>;
    }
    return null;
  };
}
