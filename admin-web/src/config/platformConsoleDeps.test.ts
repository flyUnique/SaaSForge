import { describe, expect, it, vi } from 'vitest';

import {
  createPlatformConsoleAlias,
  createPlatformConsoleServerFsAllow,
  platformConsoleOptimizeDepsExclude,
  platformConsoleOptimizeDepsInclude,
  platformConsoleChunks
} from './platformConsoleDeps';

describe('platformConsoleDeps', () => {
  it('resolves the stream utilities with the package entry metadata only for the same file', async () => {
    const hook = platformConsoleChunks.resolveId;
    if (typeof hook !== 'function') throw new Error('Expected a resolveId hook');
    expect(platformConsoleChunks.enforce).toBe('pre');
    const importer = '/node_modules/@assistant-ui/core/dist/runtime/index.js';
    const entry = { id: '/node_modules/assistant-stream/dist/index.js' };
    const utils = { id: '/node_modules/assistant-stream/dist/utils.js', moduleSideEffects: true };
    const sibling = { ...utils, moduleSideEffects: false };
    const resolve = vi.fn().mockResolvedValueOnce(utils).mockResolvedValueOnce(entry).mockResolvedValueOnce(sibling);
    const run = (source: string) => Reflect.apply(hook, { resolve }, [source, importer, {}]);
    expect(await run('assistant-stream')).toBeUndefined();
    expect(resolve).not.toHaveBeenCalled();
    expect(await run('assistant-stream/utils')).toBe(sibling);
    expect(resolve.mock.calls).toEqual([
      ['assistant-stream/utils', importer, { skipSelf: true }],
      ['assistant-stream', importer],
      ['./utils.js', entry.id]
    ]);
    for (const other of [null, { id: '/other/utils.js' }, { ...sibling, external: true }]) {
      resolve.mockResolvedValueOnce(utils).mockResolvedValueOnce(entry).mockResolvedValueOnce(other);
      expect(await run('assistant-stream/utils')).toBe(utils);
    }
    const external = { ...utils, external: true };
    resolve.mockReset().mockResolvedValueOnce(external);
    expect(await run('assistant-stream/utils')).toBe(external);
    expect(resolve).toHaveBeenCalledTimes(1);
  });

  it('loads the resolved icon entry before the app graph without emitting icons as another entry', async () => {
    const id = '/node_modules/@ant-design/icons/es/index.js';
    const hook = platformConsoleChunks.buildStart;
    expect(typeof hook).toBe('function');
    if (typeof hook !== 'function') return;
    const resolve = vi.fn().mockResolvedValue({ id });
    const load = vi.fn();
    const emitFile = vi.fn();
    await Reflect.apply(hook, { resolve, load, emitFile }, [{}]);
    expect(resolve).toHaveBeenCalledWith('@ant-design/icons');
    expect(load).toHaveBeenCalledWith({ id, resolveDependencies: true });
    expect(emitFile).not.toHaveBeenCalled();
  });

  it('keeps workbook entries in the same order regardless of module parse timing', async () => {
    const entry = (name: string) => '/node_modules/@univerjs/' + name + '/lib/es/index.js';
    const preset = entry('preset-sheets-core');
    const renderer = entry('engine-render');
    const fonts = '/node_modules/opentype.js/dist/opentype.mjs';
    const imports = [entry('sheets-ui'), renderer, entry('core'), entry('network')];
    const dependencies = [entry('core'), fonts];
    const modules = [preset, ...new Set([...imports, ...dependencies]), entry('docs-ui')];
    async function emitted(ids: string[]) {
      const names: string[] = [];
      const hook = platformConsoleChunks.moduleParsed;
      if (typeof hook !== 'function') throw new Error('Expected a moduleParsed hook');
      const context = {
        load: async ({ id }: { id: string }) => ({ importedIds: id === renderer ? dependencies : [] }),
        emitFile: ({ name }: { name: string }) => names.push(name)
      };
      for (const id of ids) {
        await Reflect.apply(hook, context, [{ id, importedIds: id === preset ? imports : [] }]);
      }
      return names;
    }

    const names = await emitted(modules);
    expect(await emitted([...modules].reverse())).toEqual(names);
    expect(names.sort()).toEqual(['univer-core', 'univer-engine-render', 'univer-fonts', 'univer-sheets-ui']);
    expect(await emitted([entry('core'), renderer])).toEqual([]);
  });

  it('prebundles the lazy chart, report and canvas modules before opening editors', () => {
    expect(platformConsoleOptimizeDepsInclude).toEqual(expect.arrayContaining([
      'react-dom', 'dayjs/plugin/timezone', 'echarts/core', 'react-grid-layout',
      '@univerjs/core/lib/facade', '@univerjs/preset-sheets-core', '@antv/x6'
    ]));
  });

  it('excludes the standalone pdfjs worker from Vite dependency optimization', () => {
    expect(platformConsoleOptimizeDepsExclude).toEqual(expect.arrayContaining([
      'pdfjs-dist',
      'pdfjs-dist/build/pdf.worker.min.mjs',
      'pdfjs-dist/build/pdf.worker.min.mjs?worker'
    ]));
  });

  it('uses one ES facade for the workbook and its transitive imports before matching the package root', () => {
    const aliases = createPlatformConsoleAlias('file:///workspace/saasforge/admin-web/vite.config.ts');
    for (const path of ['@univerjs/core/facade', '@univerjs/core/lib/facade'] as const) {
      expect(aliases[path]).toBe('/workspace/saasforge/admin-web/node_modules/@univerjs/core/lib/es/facade.js');
      expect(Object.keys(aliases).indexOf(path)).toBeLessThan(Object.keys(aliases).indexOf('@univerjs/core'));
    }
  });

  it('allows Vite dev server to serve the platform console workspace package', () => {
    const allowList = createPlatformConsoleServerFsAllow('file:///workspace/saasforge/admin-web/vite.config.ts');
    const normalizedAllowList = allowList.map((path) => path.replace(/\/$/, ''));

    expect(normalizedAllowList).toEqual(expect.arrayContaining([
      '/workspace/saasforge/admin-web',
      '/workspace/saasforge/packages/platform-console'
    ]));
  });
});
