import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/fileParsingToolFlowApi';
import { FileParseStageFlowAuthoring } from './FileParseStageFlowAuthoring';
import { FileParseFlowAuthoringResourcesProvider } from './FileParseFlowAuthoringResources';
import { authoringTool } from './fileParseToolFlowAuthoringFixtures';
import { createFlowNode } from './fileParseToolFlowModel';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { runtimePage } from './fileParseFlowRuntimeFixtures';
vi.mock('@antv/x6', () => ({
  Shape: { HTML: { register() {} } },
  Graph: class {
    static registerNode() {}
    getCells() {
      return [];
    }
    getCellById() {
      return undefined;
    }
    addNode() {
      return { setData() {}, isNode: () => true, size() {} };
    }
    addEdge() {}
    zoom() {
      return 1;
    }
    zoomToFit() {}
    centerCell() {}
    on() {}
    dispose() {}
    fromJSON() {}
    resize() {}
  }
}));
vi.mock('../../../shared/api/fileParsingToolFlowApi', () => ({
  listFileParseExpressionProviders: vi.fn(),
  listFileParseTools: vi.fn(),
  listFileParseFlowStageSchemas: vi.fn(),
  previewFileParseToolFlow: vi.fn()
}));
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.listFileParseExpressionProviders).mockResolvedValue([]);
  vi.mocked(api.listFileParseFlowStageSchemas).mockResolvedValue([
    {
      code: 'native.extract',
      stage: 'EXTRACT',
      version: '1',
      implementationDigest: 'a'.repeat(64),
      input: {
        schema: {
          type: 'object',
          additionalProperties: false,
          required: ['page'],
          properties: { page: { type: 'string' } }
        }
      },
      output: { schema: {} }
    }
  ]);
});
it('omits catalog paging when all tools fit on one page', async () => {
  vi.mocked(api.listFileParseTools).mockResolvedValue(
    runtimePage([authoringTool])
  );
  renderWithDesign(
    <FileParseStageFlowAuthoring
      stageCode="EXTRACT"
      value={{
        schemaVersion: 'file-parse-tool-flow/v1',
        body: createFlowNode('SEQUENCE', 'root')
      }}
      onChange={vi.fn()}
    />
  );
  await screen.findByRole('button', { name: '添加工具 fixture.read@1' });
  expect(
    screen.queryByRole('navigation', { name: '工具目录翻页' })
  ).not.toBeInTheDocument();
});
it('keeps already visited Tool Schemas while paging the catalog and loads the native Stage fields', async () => {
  vi.mocked(api.listFileParseTools).mockImplementation(async (_stage, page) =>
    page === 1
      ? { ...runtimePage([authoringTool]), hasNext: true }
      : runtimePage([
          {
            ...authoringTool,
            descriptor: { ...authoringTool.descriptor, code: 'fixture.other' }
          }
        ])
  );
  const body = createFlowNode('TOOL', 'read');
  if (body.type !== 'TOOL') throw new Error('fixture');
  body.tool = { code: 'fixture.read', version: '1' };
  body.parameters = parseJsonSource('{"amount":1}');
  body.inputs = {
    page: { type: 'REFERENCE', from: 'STAGE_INPUT', pointer: '/page' }
  };
  renderWithDesign(
    <FileParseStageFlowAuthoring
      stageCode="EXTRACT"
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body }}
      onChange={vi.fn()}
    />
  );
  await screen.findByRole('combobox', { name: 'Tool 输入 page Schema 字段' });
  expect(screen.getByLabelText('Tool 参数.amount')).toHaveValue('1');
  fireEvent.click(screen.getByRole('button', { name: '下一页工具' }));
  await waitFor(() =>
    expect(api.listFileParseTools).toHaveBeenCalledWith(
      'EXTRACT',
      2,
      expect.any(AbortSignal)
    )
  );
  await screen.findByText('第 2 页');
  expect(screen.getByLabelText('Tool 参数.amount')).toHaveValue('1');
  expect(
    screen.queryByText(/所选 Tool 不在当前目录中/)
  ).not.toBeInTheDocument();
});


it.each([false, true])('retries only a failed global catalog with shared resources %s', async (shared) => {
  vi.mocked(api.listFileParseTools).mockResolvedValue(runtimePage([authoringTool]));
  vi.mocked(api.listFileParseExpressionProviders).mockRejectedValueOnce(new Error('表达式目录暂时不可用'));
  const editor = <FileParseStageFlowAuthoring stageCode="EXTRACT"
    value={{ schemaVersion: 'file-parse-tool-flow/v1', body: createFlowNode('SEQUENCE', 'root') }} onChange={vi.fn()} />;
  renderWithDesign(shared ? <FileParseFlowAuthoringResourcesProvider>{editor}</FileParseFlowAuthoringResourcesProvider> : editor);
  await screen.findByText('表达式目录暂时不可用');
  await screen.findByRole('button', { name: '添加工具 fixture.read@1' });
  fireEvent.click(screen.getByRole('button', { name: '重新加载能力目录' }));
  await waitFor(() => expect(screen.queryByText('表达式目录暂时不可用')).not.toBeInTheDocument());
  expect(api.listFileParseExpressionProviders).toHaveBeenCalledTimes(2);
  expect(api.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(1);
  expect(api.listFileParseTools).toHaveBeenCalledTimes(1);
});
