import type { Plugin } from 'vite';

export const platformConsoleChunks: Plugin = {
  name: 'platform-console-chunks',
  apply: 'build',
  enforce: 'pre',
  async resolveId(source, importer, options) {
    if (source !== 'assistant-stream/utils') return;
    // Vite 3 picks up utils/package.json instead of the root's sideEffects declaration.
    // Resolve relative to the entry as well, but never change which file the export selects.
    const utils = await this.resolve(source, importer, { ...options, skipSelf: true });
    if (!utils || utils.external) return utils;
    const entry = await this.resolve('assistant-stream', importer);
    if (!entry || entry.external) return utils;
    const sibling = await this.resolve('./utils.js', entry.id);
    return sibling?.id === utils.id && !sibling.external ? sibling : utils;
  },
  async buildStart() {
    // Resolve the icon barrel before Ant Design's individual imports. Otherwise their
    // parse order can change Rollup's generated aliases and invalidate the shared UI.
    const icons = await this.resolve('@ant-design/icons');
    if (icons && !icons.external) await this.load({ id: icons.id, resolveDependencies: true });
  },
  // Emit the workbook engines in dependency order. Independent moduleParsed callbacks
  // can reorder shared RxJS exports and invalidate every engine that imports them.
  async moduleParsed({ id, importedIds }) {
    if (!id.endsWith('/@univerjs/preset-sheets-core/lib/es/index.js')) return;
    const renderer = importedIds.find(path => path.endsWith('/@univerjs/engine-render/lib/es/index.js'));
    const dependencies = renderer ? (await this.load({ id: renderer, resolveDependencies: true })).importedIds : [];
    new Set([...dependencies, ...importedIds]).forEach(path => {
      const engine = /\/@univerjs\/(core|engine-formula|engine-render|sheets|sheets-ui|docs-ui|sheets-formula|ui)\/lib\/es\/index\.js$/.exec(path)?.[1];
      const name = engine ?? (path.endsWith('/opentype.js/dist/opentype.mjs') ? 'fonts' : undefined);
      if (name) this.emitFile({ type: 'chunk', id: path, name: 'univer-' + name, preserveSignature: false });
    });
  }
};

export const platformConsoleAliasTargets = {
  '@saasforge/platform-console/account-security': '../packages/platform-console/src/pages/account-security/AccountSecurityPage.tsx',
  '@saasforge/platform-console/api/httpClient': '../packages/platform-console/src/shared/api/httpClient.ts',
  '@saasforge/platform-console/api/authSessionStorage': '../packages/platform-console/src/shared/api/authSessionStorage.ts',
  '@saasforge/platform-console/api/authApi': '../packages/platform-console/src/shared/api/authApi.ts',
  '@saasforge/platform-console/api/authTypes': '../packages/platform-console/src/shared/api/authTypes.ts',
  '@saasforge/platform-console/api/iamApi': '../packages/platform-console/src/shared/api/iamApi.ts',
  '@saasforge/platform-console/api/strictValues': '../packages/platform-console/src/shared/api/strictValues.ts',
  '@saasforge/platform-console/api/pageResult': '../packages/platform-console/src/shared/api/pageResult.ts',
  '@saasforge/platform-console/api/pageTypes': '../packages/platform-console/src/shared/api/pageTypes.ts',
  '@saasforge/platform-console/api/fileApi': '../packages/platform-console/src/shared/api/fileApi.ts',
  '@saasforge/platform-console': '../packages/platform-console/src/index.ts',
  '@ag-ui/core/schemas': './node_modules/@ag-ui/core/dist/schemas.mjs',
  '@ag-ui/core': './node_modules/@ag-ui/core',
  '@assistant-ui/react': './node_modules/@assistant-ui/react',
  '@antv/x6': './node_modules/@antv/x6',
  '@antv/x6-plugin-clipboard': './node_modules/@antv/x6-plugin-clipboard',
  '@antv/x6-plugin-history': './node_modules/@antv/x6-plugin-history',
  '@antv/x6-plugin-keyboard': './node_modules/@antv/x6-plugin-keyboard',
  '@antv/x6-plugin-minimap': './node_modules/@antv/x6-plugin-minimap',
  '@antv/x6-plugin-selection': './node_modules/@antv/x6-plugin-selection',
  '@antv/x6-plugin-snapline': './node_modules/@antv/x6-plugin-snapline',
  '@ant-design/icons': './node_modules/@ant-design/icons',
  '@ant-design/cssinjs': './node_modules/@ant-design/cssinjs',
  '@testing-library/react': './node_modules/@testing-library/react',
  '@testing-library/jest-dom/vitest': './node_modules/@testing-library/jest-dom/vitest.js',
  '@testing-library/user-event': './node_modules/@testing-library/user-event',
  '@univerjs/preset-sheets-core/locales/zh-CN': './node_modules/@univerjs/preset-sheets-core/lib/es/locales/zh-CN.js',
  '@univerjs/preset-sheets-core': './node_modules/@univerjs/preset-sheets-core',
  // Resolve both entry points before the package alias consumes the subpath.
  '@univerjs/core/facade': './node_modules/@univerjs/core/lib/es/facade.js',
  '@univerjs/core/lib/facade': './node_modules/@univerjs/core/lib/es/facade.js',
  '@univerjs/core': './node_modules/@univerjs/core',
  antd: './node_modules/antd',
  dayjs: './node_modules/dayjs',
  dompurify: './node_modules/dompurify',
  echarts: './node_modules/echarts',
  'pdfjs-dist': './node_modules/pdfjs-dist',
  react: './node_modules/react',
  'react-dom': './node_modules/react-dom',
  'react-grid-layout': './node_modules/react-grid-layout',
  'react-markdown': './node_modules/react-markdown',
  'react-router-dom': './node_modules/react-router-dom',
  'remark-gfm': './node_modules/remark-gfm',
  vitest: './node_modules/vitest'
} as const;

// Resolve lazy workspace dependencies up front. A Vite reload discards unsaved edits and mock sessions.
export const platformConsoleOptimizeDepsInclude = [
  'react-dom',
  'dayjs',
  'dayjs/plugin/timezone',
  'dayjs/plugin/utc',
  'dompurify',
  'pdf-lib',
  'fflate',
  '@univerjs/core',
  '@univerjs/core/lib/facade',
  '@univerjs/preset-sheets-core',
  '@univerjs/preset-sheets-core/locales/zh-CN',
  '@antv/x6',
  '@antv/x6-plugin-keyboard',
  '@antv/x6-plugin-minimap',
  '@antv/x6-plugin-selection',
  '@antv/x6-plugin-snapline',
  '@ant-design/icons',
  '@ant-design/cssinjs',
  'echarts/core',
  'echarts/charts',
  'echarts/components',
  'echarts/renderers',
  'react-grid-layout',
  '@ag-ui/core',
  '@ag-ui/core/schemas',
  '@assistant-ui/react',
  'react-markdown',
  'remark-gfm'
] as const;

export const platformConsoleOptimizeDepsExclude = [
  'pdfjs-dist',
  'pdfjs-dist/build/pdf.worker.min.mjs',
  'pdfjs-dist/build/pdf.worker.min.mjs?worker'
] as const;

export const platformConsoleServerFsAllowTargets = [
  './',
  '../packages/platform-console'
] as const;

export type PlatformConsoleAlias = Record<keyof typeof platformConsoleAliasTargets, string>;

export function createPlatformConsoleAlias(configUrl: string | URL): PlatformConsoleAlias {
  return Object.fromEntries(
    Object.entries(platformConsoleAliasTargets).map(([name, target]) => [
      name,
      resolveConfigRelativePath(target, configUrl)
    ])
  ) as PlatformConsoleAlias;
}

export function createPlatformConsoleServerFsAllow(configUrl: string | URL) {
  return platformConsoleServerFsAllowTargets.map((target) => resolveConfigRelativePath(target, configUrl));
}

function resolveConfigRelativePath(target: string, configUrl: string | URL) {
  return decodeURIComponent(new URL(target, configUrl).pathname);
}
