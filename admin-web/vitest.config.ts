import { defineConfig } from 'vitest/config';

import {
  createPlatformConsoleAlias,
  platformConsoleOptimizeDepsExclude
} from './src/config/platformConsoleDeps';

const platformConsoleAlias = createPlatformConsoleAlias(import.meta.url);
const testSetupFile = decodeURIComponent(new URL('./src/test-setup.ts', import.meta.url).pathname);

export default defineConfig({
  esbuild: {
    jsx: 'automatic'
  },
  resolve: {
    alias: platformConsoleAlias
  },
  optimizeDeps: {
    exclude: [...platformConsoleOptimizeDepsExclude]
  },
  test: {
    include: [
      'admin-web/src/**/*.test.{ts,tsx}',
      'admin-web/preview/mocks/**/*.test.ts',
      'packages/platform-console/src/**/*.test.{ts,tsx}'
    ],
    environment: 'jsdom',
    setupFiles: [testSetupFile],
    // Large console workspaces are expensive to mount in JSDOM. Leave CPU and memory for the host.
    minThreads: 1,
    maxThreads: 3,
    testTimeout: 10000
  }
});
