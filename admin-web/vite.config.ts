import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

import { installCozeWorkflowAssets } from './src/config/installCozeWorkflowAssets';
import { createLocalStackConfig } from './src/config/localStackConfig';
import { stripBrowserCookiesFromProxyRequest } from './src/config/devProxy';
import {
  createPlatformConsoleAlias,
  createPlatformConsoleServerFsAllow,
  platformConsoleOptimizeDepsExclude,
  platformConsoleOptimizeDepsInclude,
  platformConsoleChunks
} from './src/config/platformConsoleDeps';

const platformConsoleAlias = createPlatformConsoleAlias(import.meta.url);

export default defineConfig(() => {
  installCozeWorkflowAssets(import.meta.url);
  const localStack = createLocalStackConfig();
  return {
    plugins: [react(), platformConsoleChunks],
    // The HTML and module scripts are UTF-8. Keep localized text in that encoding.
    esbuild: { charset: 'utf8' },
    resolve: {
      alias: platformConsoleAlias
    },
    optimizeDeps: {
      include: [...platformConsoleOptimizeDepsInclude],
      exclude: [...platformConsoleOptimizeDepsExclude]
    },
    server: {
      host: localStack.host,
      port: localStack.port,
      strictPort: localStack.strictPort,
      // A parallel production build must not reload the in-memory prototype session.
      watch: { ignored: ['**/dist/**'] },
      fs: {
        allow: createPlatformConsoleServerFsAllow(import.meta.url)
      },
      proxy: {
        '/api/v1': {
          target: localStack.backendUrl,
          changeOrigin: true,
          configure(proxy) {
            proxy.on('proxyReq', stripBrowserCookiesFromProxyRequest);
          }
        }
      }
    },
    build: {
      target: 'es2020',
      chunkSizeWarningLimit: 1000,
      rollupOptions: {
        output: {
          manualChunks(id) {
            // Keep common runtime helpers in the existing entry dependency, and RxJS behind lazy routes.
            if (id === '\0vite/preload-helper' || /\/node_modules\/(?:react|react-dom|react-router-dom|react-is|@babel\/runtime)\//.test(id)) {
              return 'react';
            }
            if (id.includes('/node_modules/rxjs/')) return 'rxjs';
            // Cache only controls already loaded at sign-in. Grouping the entire Ant Design
            // barrel (or the form entry) also pulls in the report designer's color picker.
            if (/\/node_modules\/(rc-dialog|rc-input|rc-notification|rc-textarea)\/es\/index\.js$/.test(id)
              || /\/node_modules\/antd\/es\/(alert|button|card|divider|drawer|layout|result|segmented|select|space|spin|tabs)\/index\.js$/.test(id)) {
              return 'ui-base';
            }
          }
        },
        onwarn(warning, warn) {
          if (warning.code === 'MODULE_LEVEL_DIRECTIVE') {
            return;
          }

          warn(warning);
        }
      }
    }
  };
});
