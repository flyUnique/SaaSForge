#!/usr/bin/env node
import { createRequire } from 'node:module';
import { createHash } from 'node:crypto';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const ts = createRequire(join(root, 'admin-web/package.json'))('typescript');
const parse = (file, source) => ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
const normalize = text => text.replace(/\s+/g, ' ').trim();

export function inspectInteractions(file, source) {
  const ast = parse(file, source), aliases = new Map(), components = [], events = [];
  function imports(node) {
    if (ts.isImportSpecifier(node)) aliases.set(node.name.text, (node.propertyName ?? node.name).text);
    ts.forEachChild(node, imports);
  }
  imports(ast);
  function visit(node) {
    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(ast), line = ast.getLineAndCharacterOfPosition(node.getStart(ast)).line + 1;
      const entry = { file, line, tag, component: aliases.get(tag) ?? tag };
      components.push(entry);
      for (const attr of node.attributes.properties) {
        if (ts.isJsxAttribute(attr) && /^on[A-Z]/.test(attr.name.text) && attr.initializer) {
          const value = attr.initializer;
          const handler = normalize(ts.isJsxExpression(value) ? value.expression?.getText(ast) ?? '' : value.getText(ast));
          events.push({ ...entry, event: attr.name.text, handler });
        }
      }
    }
    ts.forEachChild(node, visit);
  }
  visit(ast);
  return { components, events };
}

export function inspectRoutes(file, source) {
  const ast = parse(file, source), routes = [];
  function add(path, node, page) { routes.push({ file, path: path === '*' ? path : `/${path.replace(/^\//, '')}`, line: ast.getLineAndCharacterOfPosition(node.getStart(ast)).line + 1, ...(page ? { page } : {}) }); }
  function visit(node) {
    if (ts.isCallExpression(node) && /^(platformAdminRoute|platformPermissionRoute)$/.test(node.expression.getText(ast)) && ts.isStringLiteral(node.arguments[0])) {
      add(node.arguments[0].text, node, node.arguments[2]?.getText(ast));
    }
    if (ts.isObjectLiteralExpression(node)) {
      const property = name => node.properties.find(p => ts.isPropertyAssignment(p) && p.name.getText(ast) === name);
      const path = property('path')?.initializer;
      if (path && ts.isStringLiteral(path)) add(path.text, node);
      else if (property('index')?.initializer.kind === ts.SyntaxKind.TrueKeyword) add('', node);
    }
    ts.forEachChild(node, visit);
  }
  visit(ast);
  return routes.filter((route, index) => routes.findIndex(other => other.path === route.path) === index);
}

const eventKey = event => JSON.stringify([event.file, event.component, event.event, event.handler]);
export function missingInteractions(before, after) {
  const remaining = new Map();
  for (const event of after) remaining.set(eventKey(event), (remaining.get(eventKey(event)) ?? 0) + 1);
  return before.filter(event => {
    const key = eventKey(event), count = remaining.get(key) ?? 0;
    if (!count) return true;
    remaining.set(key, count - 1);
    return false;
  });
}

function filesIn(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap(entry => {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) return ['test-support', '__tests__'].includes(entry.name) ? [] : filesIn(path);
    return /\.(tsx?|css|json)$/.test(entry.name) && !/\.(test|spec)\./.test(entry.name) && !entry.name.endsWith('.d.ts') && entry.name !== 'test-setup.ts' ? [path] : [];
  });
}

export function inventoryWorkspace() {
  const files = [], components = [], events = [];
  for (const path of [join(root, 'admin-web/src'), join(root, 'packages/platform-console/src')].flatMap(filesIn).sort()) {
    const file = relative(root, path), source = readFileSync(path, 'utf8');
    const result = path.endsWith('.tsx') ? inspectInteractions(file, source) : { components: [], events: [] };
    files.push({ file, sha256: createHash('sha256').update(source).digest('hex'), components: result.components.length, events: result.events.length,
      protected: /\/(?:shared\/hooks|shared\/api|features\/auth|features\/permissions|iam)\/|(?:routePermissions|permissions|routes|router)\.tsx?$/.test(file) });
    components.push(...result.components); events.push(...result.events);
  }
  const routes = ['packages/platform-console/src/routes.tsx', 'admin-web/src/app/router/router.tsx'].flatMap(file => inspectRoutes(file, readFileSync(join(root, file), 'utf8'))).filter(route => route.path !== '/platform/reports/test-canvas');
  return { scope: '完整生产源码、路由与 JSX 事件静态库存；不等于逐状态浏览器验收', files, routes, components, events };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const result = inventoryWorkspace(), output = process.argv[process.argv.indexOf('--output') + 1];
  if (process.argv.includes('--output')) writeFileSync(resolve(output), JSON.stringify(result, null, 2) + '\n');
  if (process.argv.includes('--compare')) {
    const before = JSON.parse(readFileSync(process.argv[process.argv.indexOf('--compare') + 1], 'utf8'));
    const reviewIndex = process.argv.indexOf('--reviewed');
    const reviewed = reviewIndex >= 0 ? JSON.parse(readFileSync(process.argv[reviewIndex + 1], 'utf8')) : {};
    const rawMissing = missingInteractions(before.events, result.events);
    const acceptedEvents = (reviewed.eventReplacements ?? []).filter(event => result.files.find(file => file.file === event.file)?.sha256 === event.afterSha256);
    const missing = missingInteractions(rawMissing, acceptedEvents);
    const protectedChanges = before.files.filter(file => file.protected && result.files.find(next => next.file === file.file)?.sha256 !== file.sha256)
      .filter(file => !(reviewed.presentationChanges ?? []).some(accepted => accepted.file === file.file && accepted.beforeSha256 === file.sha256 && accepted.afterSha256 === result.files.find(next => next.file === file.file)?.sha256));
    const removedRoutes = (before.routes ?? []).filter(route => !result.routes.some(next => next.file === route.file && next.path === route.path));
    console.log(JSON.stringify({ missingInteractions: missing, protectedChanges, removedRoutes, reviewedEventReplacements: rawMissing.length - missing.length }, null, 2));
    if (missing.length || protectedChanges.length || removedRoutes.length) process.exitCode = 1;
  }
  console.log(`Inventory: ${result.routes.length} routes, ${result.files.length} files, ${result.components.length} JSX elements, ${result.events.length} event entries.`);
}
