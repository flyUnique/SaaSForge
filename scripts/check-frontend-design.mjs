#!/usr/bin/env node
import { createRequire } from 'node:module';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const ts = createRequire(join(root, 'admin-web/package.json'))('typescript');
const exceptionFile = join(root, 'scripts/frontend-design-exceptions.json');

function attribute(node, name) {
  return node.attributes.properties.find((p) => ts.isJsxAttribute(p) && p.name.getText() === name);
}
function literal(node, name) {
  const value = attribute(node, name)?.initializer;
  if (!value) return undefined;
  if (ts.isStringLiteral(value)) return value.text;
  return ts.isJsxExpression(value) ? value.expression?.getText() : undefined;
}
function hasLabel(node, externalLabels = new Set()) {
  if (attribute(node, 'aria-label') || attribute(node, 'aria-labelledby')) return true;
  if (externalLabels.has(literal(node, 'id'))) return true;
  for (let parent = node.parent; parent; parent = parent.parent) {
    if (!ts.isJsxElement(parent)) continue;
    const opening = parent.openingElement;
    if (opening.tagName.getText() === 'label') return true;
    if (opening.tagName.getText().endsWith('.Item') && (attribute(opening, 'label') || attribute(opening, 'hidden'))) return true;
  }
  return false;
}

/** AST inventory and a narrow recurrence gate; browser behavior is recorded separately. */
export function inspectSource(file, source, exceptions = []) {
  const ast = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, file.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const controls = [], failures = [], candidates = [];
  const exceptionUse = new Map();
  function registeredException(tag) {
    const entry = exceptions.find(e => e.file === file && e.tag === tag && e.reason);
    if (!entry) return false;
    const count = (exceptionUse.get(tag) ?? 0) + 1;
    exceptionUse.set(tag, count);
    return count <= (entry.maxCount ?? 1);
  }
  const externalLabels = new Set();
  function labels(node) {
    if ((ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) && (node.tagName.getText(ast) === 'label' || node.tagName.getText(ast) === 'Form.Item')) {
      const id = literal(node, 'htmlFor');
      if (id) externalLabels.add(id);
    }
    ts.forEachChild(node, labels);
  }
  labels(ast);
  function visit(node) {
    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(ast);
      const line = ast.getLineAndCharacterOfPosition(node.getStart(ast)).line + 1;
      const entry = { file, line, tag, name: literal(node, 'aria-label'), className: literal(node, 'className') };
      if (/^(select|input|textarea|button|form)$/.test(tag) || /(?:^|\.)(Select|Input|TextArea|InputNumber|DatePicker|RangePicker|Checkbox|Radio|Button|MenuButton|ActionMenu|Switch|Search)$/.test(tag)) {
        controls.push(entry);
      }
      const fail = (rule, detail) => failures.push({ ...entry, rule, detail });
      if (tag === 'select' || tag === 'textarea') fail('standard-control', '普通表单必须使用标准组件');
      if (tag === 'input') {
        const type = literal(node, 'type');
        if (!['file', 'hidden'].includes(type)) fail('standard-control', '可见文字、数字、日期和布尔输入必须使用标准组件');
        else if (type === 'file') {
          const allowed = registeredException('input');
          if (!allowed) fail('registered-exception', '文件协议输入需要登记触发入口与用途');
          if (!hasLabel(node, externalLabels)) fail('file-input-name', '文件选择需有可访问名称');
          if (!attribute(node, 'hidden') && literal(node, 'tabIndex') !== '-1') fail('file-input-focus', '由可见控件触发的文件协议输入不得产生隐藏Tab停靠');
        }
      }
      if (tag === 'button') {
        if (!['button', 'submit', 'reset'].includes(literal(node, 'type'))) fail('button-type', '原生按钮需要显式声明type，避免误提交');
        if (!registeredException(tag)) fail('registered-exception', '定制交互按钮必须登记具体用途，普通操作使用Button');
      }
      if (/^(Select|Input|Input\.Search|Input\.TextArea|InputNumber|DatePicker|DatePicker\.RangePicker|Switch)$/.test(tag) && literal(node, 'type') !== 'hidden' && !hasLabel(node, externalLabels)) {
        candidates.push({ ...entry, rule: 'control-name', detail: '需要人工核对外部label/id、组合控件或动态名称' });
      }
      if (['Button', 'MenuButton', 'ActionMenu'].includes(tag) && ts.isJsxSelfClosingElement(node) && !hasLabel(node, externalLabels) && !attribute(node, 'title')) {
        candidates.push({ ...entry, rule: 'icon-button-name', detail: '无正文的按钮需要可访问名称或由组合组件提供名称' });
      }
    }
    ts.forEachChild(node, visit);
  }
  visit(ast);
  return { controls, failures, candidates };
}

function filesIn(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) return ['test-support', '__tests__'].includes(entry.name) ? [] : filesIn(path);
    return /\.(tsx?|css)$/.test(entry.name) && !/\.(test|spec)\./.test(entry.name) && entry.name !== 'test-setup.ts' && !entry.name.endsWith('.d.ts') ? [path] : [];
  });
}

export function auditWorkspace() {
  const exceptions = JSON.parse(readFileSync(exceptionFile, 'utf8'));
  const files = [], controls = [], failures = [], candidates = [];
  for (const path of [join(root, 'admin-web/src'), join(root, 'packages/platform-console/src')].flatMap(filesIn)) {
    const file = relative(root, path), source = readFileSync(path, 'utf8');
    const result = path.endsWith('.css') ? { controls: [], failures: [], candidates: [] } : inspectSource(file, source, exceptions);
    if (path.endsWith('.css') && /(?:html|body|#root)[\s\S]{0,100}min-width:\s*(?:1[0-9]{3}|[2-9][0-9]{3})px/.test(source)) {
      result.failures.push({ file, line: 1, rule: 'page-reflow', detail: '根页面不得设置桌面最小宽度' });
    }
    files.push({ file, sha256: createHash('sha256').update(source).digest('hex'), controls: result.controls.length, nameCandidates: result.candidates.length });
    controls.push(...result.controls); failures.push(...result.failures); candidates.push(...result.candidates);
  }
  return { generatedAt: new Date().toISOString(), scope: '生产TS/TSX/CSS静态检查；不代表浏览器交互或WCAG认证', files, controls, failures, candidates, exceptions };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const report = auditWorkspace();
  const index = process.argv.indexOf('--output');
  if (index >= 0) writeFileSync(resolve(process.argv[index + 1]), JSON.stringify(report, null, 2) + '\n');
  console.log(`Frontend design: ${report.files.length} files, ${report.controls.length} controls, ${report.failures.length} failures, ${report.candidates.length} naming review candidates.`);
  for (const item of report.failures) console.error(`${item.file}:${item.line} [${item.rule}] ${item.detail}`);
  process.exitCode = report.failures.length ? 1 : 0;
}
