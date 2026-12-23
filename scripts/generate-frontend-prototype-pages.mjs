#!/usr/bin/env node
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import vm from 'node:vm';

const root = resolve(import.meta.dirname, '..');
const html = readFileSync(resolve(root, 'admin-web/preview/prototype-hub.html'), 'utf8');
const script = html.match(/<script>([\s\S]*)<\/script>/)?.[1];
if (!script) throw new Error('prototype-hub.html is missing its inline script');
const pageSpecSource = script.slice(script.indexOf('function pageSpec()'), script.indexOf('function pageFrame'));
const context = { state: { selectedPath: '', selectedLabel: '' } };
vm.createContext(context);
vm.runInContext(pageSpecSource, context);

const manifest = JSON.parse(readFileSync(resolve(root, 'admin-web/preview/prototype-manifest.json'), 'utf8'));
const entries = (manifest.entries ?? []).map((entry) => {
  context.state.selectedPath = entry.previewPath;
  context.state.selectedLabel = entry.title;
  const spec = context.pageSpec();
  const specialKind = entry.previewPath === '/login'
    ? 'login'
    : entry.previewPath === '//'
      ? 'root-redirect'
      : entry.previewPath === '/dashboard'
        ? 'dashboard-entry'
        : spec.kind;
  return {
    previewPath: entry.previewPath,
    routePattern: entry.routePattern,
    title: entry.title,
    pageSource: entry.pageSource,
    kind: specialKind,
    rendering: specialKind === 'unknown' ? 'unmapped' : 'page-specific'
  };
});

const output = {
  generatedFrom: 'admin-web/preview/prototype-hub.html::pageSpec',
  entries
};
writeFileSync(resolve(root, 'admin-web/preview/prototype-page-map.json'), `${JSON.stringify(output, null, 2)}\n`);
console.log(`Generated page-specific mock mappings for ${entries.length} routes.`);
