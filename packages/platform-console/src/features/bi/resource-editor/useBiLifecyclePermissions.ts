import { usePermission } from '../../permissions/usePermission';
import type { BiLifecyclePermissions } from './biLifecycleModel';

/** Use the same authenticated permission contract for embedded and route editors. */
export function useBiLifecyclePermissions(resource: 'dataset' | 'semantic' | 'chart' | 'dashboard'): BiLifecyclePermissions {
  const canRead = usePermission([`bi:${resource}:read`]);
  const canWrite = usePermission([`bi:${resource}:write`]);
  const canPublish = usePermission([`bi:${resource}:publish`]);
  return { canRead, canWrite, canPublish };
}
