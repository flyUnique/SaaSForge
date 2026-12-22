#!/usr/bin/env node
import { createRequire } from 'node:module';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import { createHash } from 'node:crypto';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const ts = createRequire(resolve(root, 'admin-web/package.json'))('typescript');

// Only repository-owned pure fixture declarations are selected; no test or app is imported.
function example(file, expression, variables = [], input) {
  const source = readFileSync(resolve(root, file), 'utf8');
  const ast = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const statements = ast.statements.flatMap(node => {
    if (ts.isFunctionDeclaration(node)) return [node.getText(ast)];
    if (ts.isVariableStatement(node) && node.declarationList.declarations.some(d => variables.includes(d.name.getText(ast)))) return [node.getText(ast)];
    return [];
  });
  const js = ts.transpileModule(statements.join('\n') + `\nJSON.stringify(${expression});`, { compilerOptions: { target: ts.ScriptTarget.ES2020, jsx: ts.JsxEmit.React } }).outputText;
  return JSON.parse(vm.runInNewContext(js, { input, createHash }, { timeout: 1000 }));
}

export const workflowFixtureAnalysis = input => example('admin-web/e2e/workflow-graph-designer.spec.ts', 'draftAnalysis(input)', [], input);

export function buildFrontendFixtures() {
  const prefix = 'packages/platform-console/src/';
  const datasetFile = prefix + 'features/bi/dataset-editor/DatasetEditor.test.tsx';
  const data = example(datasetFile, '({ query:publishedQuery, dataset, datasetVersion:draftVersion })', ['publishedQuery', 'dataset', 'draftVersion']);
  const chart = example(prefix + 'features/bi/chart-editor/ChartEditorWorkspace.test.tsx', '({dimensionVersion,metricVersion,chartVersion})', ['dimensionVersion', 'metricVersion', 'chartVersion']);
  const replacements = { 'dataset-version': '201', dataset: '101', 'query-version': '401', 'dimension-version': '211', dimension: '111', 'metric-version': '221', metric: '121', 'chart-version': '231', chart: '131' };
  for (const key of Object.keys(chart)) chart[key] = JSON.parse(JSON.stringify(chart[key], (_key, value) => replacements[value] ?? value));
  const definition = example(prefix + 'pages/reports/ReportDesignerPage.test.tsx', "version('7')");
  const snapshot = example(prefix + 'features/reporting/sharing/PublicReportSharePage.test.tsx', 'snapshot({workbookProjection:workbookProjection()})');
  return {
    provenance: 'Synthetic fixtures copied from existing repository regression declarations; no real business data or credentials.',
    ...data, ...chart,
    workflow: example(prefix + 'shared/api/workflowRunApi.test.ts', 'runtimeResponse()'),
    workflowTemplate: example('admin-web/e2e/workflow-graph-designer.spec.ts', 'emptyGraphTemplate()'),
    workflowCatalog: example('admin-web/e2e/workflow-graph-designer.spec.ts', 'designerCatalog()'),
    agentDefinition: example(prefix + 'shared/api/agentApi.test.ts', 'definitionResponse()'),
    agentContent: example(prefix + 'pages/agent-studio/AgentStudioPage.test.tsx', 'draftContent()'),
    reportVersion: definition,
    reportSnapshot: snapshot,
    installation: example(prefix + 'pages/metadata-releases/MetadataReleaseDetailPage.test.tsx', 'installation()'),
    installationContext: example(prefix + 'pages/metadata-releases/MetadataReleaseDetailPage.test.tsx', 'reportContext()'),
    dashboardDefinition: example(prefix + 'features/bi/dashboard-viewer/DashboardViewer.test.tsx', 'definition()')
  };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const target = resolve(root, 'scripts/tests/fixtures/frontend-rollout/resources.json');
  mkdirSync(dirname(target), { recursive: true });
  const fixtures = buildFrontendFixtures();
  writeFileSync(target, JSON.stringify(fixtures, null, 2) + '\n');
  console.log(`Generated synthetic resource fixtures: ${Object.keys(fixtures).length} groups.`);
}
