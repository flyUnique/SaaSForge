import { createPermissionGate } from '@saasforge/platform-console';
import { usePermissionRequirement } from './usePermission';

export const PermissionGate = createPermissionGate(usePermissionRequirement);
