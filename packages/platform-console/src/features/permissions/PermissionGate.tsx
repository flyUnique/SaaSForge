import { createPermissionGate } from './createPermissionGate';
import { usePermissionRequirement } from './usePermission';

export const PermissionGate = createPermissionGate(usePermissionRequirement);
