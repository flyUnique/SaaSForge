import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

function readEnvironment(file: string): Record<string, string> {
  if (!existsSync(file)) {
    if (process.env.APP_ENV_FILE) throw new Error(`Explicit environment file not found: ${file}`);
    return {};
  }
  const result: Record<string, string> = {};
  for (let line of readFileSync(file, 'utf8').split('\n')) {
    line = line.replace(/\r$/, '');
    if (line.startsWith('export ')) line = line.slice(7);
    const match = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/.exec(line);
    if (!match) continue;
    let value = match[2];
    if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
      value = value.slice(1, -1);
    }
    if (!(match[1] in result)) result[match[1]] = value;
  }
  return result;
}

function port(key: string, value: string): number {
  if (!/^\d{1,5}$/.test(value) || Number(value) < 1 || Number(value) > 65535) {
    throw new Error(`Invalid ${key}: expected port 1..65535`);
  }
  return Number(value);
}

export function createLocalStackConfig() {
  const environment = process.env.APP_ENV || 'local';
  if (!['local', 'test', 'prod'].includes(environment)) throw new Error('Invalid APP_ENV');
  const file = process.env.APP_ENV_FILE || fileURLToPath(new URL(`../../../config/env/.env.${environment}`, import.meta.url));
  const config = { ...readEnvironment(file), ...process.env };
  const backendPort = port('SERVER_PORT', config.SERVER_PORT || (environment === 'local' ? '19080' : ''));
  const frontendPort = port('ADMIN_WEB_PORT', config.ADMIN_WEB_PORT || (environment === 'local' ? '15173' : ''));
  if (backendPort === frontendPort) throw new Error('SERVER_PORT and ADMIN_WEB_PORT must differ');
  const target = config.ADMIN_WEB_BACKEND_URL || `http://127.0.0.1:${backendPort}`;
  const url = new URL(target);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) {
    throw new Error('Invalid ADMIN_WEB_BACKEND_URL: expected HTTP(S) backend URL without credentials');
  }
  return { host: config.ADMIN_WEB_HOST || '127.0.0.1', port: frontendPort, strictPort: true, backendUrl: target };
}
