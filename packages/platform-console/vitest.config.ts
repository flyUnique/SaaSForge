import { fileURLToPath } from 'node:url';

import {
  createPlatformConsoleAlias,
  createPlatformConsoleServerFsAllow,
  platformConsoleOptimizeDepsExclude
} from '../../admin-web/src/config/platformConsoleDeps';

const packageRoot = fileURLToPath(new URL('.', import.meta.url));
const adminWebConfigUrl = new URL('../../admin-web/vitest.config.ts', import.meta.url);
const adminWebTestSetup = fileURLToPath(new URL('../../admin-web/src/test-setup.ts', import.meta.url));

export default {
  root: packageRoot,
  esbuild: {
    jsx: 'automatic'
  },
  resolve: {
    alias: createPlatformConsoleAlias(adminWebConfigUrl)
  },
  optimizeDeps: {
    exclude: [...platformConsoleOptimizeDepsExclude]
  },
  server: {
    fs: {
      allow: createPlatformConsoleServerFsAllow(adminWebConfigUrl)
    }
  },
  test: {
    environment: 'jsdom',
    setupFiles: [adminWebTestSetup],
    testTimeout: 30000,
    include: ['src/**/*.{test,spec}.?(c|m)[jt]s?(x)']
  }
};
