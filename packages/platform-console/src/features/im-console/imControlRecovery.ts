import { saveSessionRecovery, loadSessionRecovery, removeSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import type { Parser } from '../../shared/api/wire';
const prefix = 'saasforge.im.controls';
export function rememberImControl(name: string, body: unknown) { saveSessionRecovery(prefix, name, body); }
export function recoverImControl<T>(name: string, parse: Parser<T>): T | undefined { return loadSessionRecovery(prefix, name, parse); }
export function clearImControl(name: string) { removeSessionRecovery(prefix, name); }
