import { act, cleanup, fireEvent, screen, within, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Grid } from 'antd';
import { createRef } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { fileParseStageCodes } from '../../entities/file-parsing/types';
import type { FileParseCapabilityCatalog, FileParseStageCode, FileParseStageDefinition } from '../../entities/file-parsing/types';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import * as flowApi from '../../shared/api/fileParsingToolFlowApi';
import { FileParseProfileDefinitionEditor, type FileParseProfileDefinitionEditorHandle } from '../../features/file-parsing/profile-editor/FileParseProfileDefinitionEditor';
import { createDefaultDefinitionFormValue, stageLabel, type FileParseProfileDefinitionFormValue } from '../../features/file-parsing/profile-editor/fileParseProfileEditorOptions';
const codes = ['INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE'] as const;
const catalog: FileParseCapabilityCatalog = {
  contentTypes: ['application/pdf'], businessHandlers: [], routePolicies: [{ policyCode: 'local' }, { policyCode: 'local-only-v1' }],
  processors: [...codes, 'CLEAN' as FileParseStageCode, 'MAP' as FileParseStageCode].map(stageCode => ({
    stageCode, processorCode: `registered.${stageCode}`, processorVersion: '2', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: true
  }))
};
function fixture(): FileParseProfileDefinitionFormValue {
  return { ...createDefaultDefinitionFormValue(catalog), stageConfig: codes.map((stageCode, index) => ({
    stageCode, processorCode: `registered.${stageCode}`, processorVersion: '2', routePolicyCode: 'local',
    weight: 25, skipped: false, safeParameters: { marker: `${stageCode}-${index}`, nested: { enabled: true } }
  })) };
}
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
it('preserves fields across four pages and returns to unfinished output JSON on whole-profile validation', async () => {
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={fixture()} onChange={vi.fn()} catalog={catalog} />);
  fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '123' } });
  await userEvent.click(screen.getByRole('tab', { name: /输出结构/ }));
  expect(screen.getByLabelText('最大页数')).not.toBeVisible();
  await userEvent.click(screen.getByRole('button', { name: '新增 Schema 字段' }));
  await userEvent.click(screen.getByRole('tab', { name: /质量与留存/ }));
  await act(async () => { await expect(ref.current!.validate()).rejects.toThrow(); });
  expect(screen.getAllByLabelText(/^输出 Schema键 /).at(-1)).toBeVisible();
  expect(screen.getAllByLabelText(/^输出 Schema键 /).at(-1)).toHaveValue('');
  await userEvent.click(screen.getByRole('tab', { name: /输入策略/ }));
  expect(screen.getByLabelText('最大页数')).toHaveValue('123');
});

it('locates a form error on a hidden page during full-profile validation', async () => {
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={fixture()} onChange={vi.fn()} catalog={catalog} />);
  fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '' } });
  await userEvent.click(screen.getByRole('tab', { name: /质量与留存/ }));
  await act(async () => { await expect(ref.current!.validate()).rejects.toMatchObject({ errorFields: expect.any(Array) }); });
  expect(screen.getByLabelText('最大页数')).toBeVisible();
});

it('can navigate a read-only profile and select Flow nodes with the keyboard without enabling editing', async () => {
  const { createFlowNode } = await import('../../features/file-parsing/tool-flow/fileParseToolFlowModel');
  const value = fixture();
  const body = createFlowNode('SEQUENCE', 'root');
  if (body.type !== 'SEQUENCE') throw new Error('Invalid fixture');
  body.steps.push(createFlowNode('SEQUENCE', 'child'));
  value.stageConfig[1] = { ...value.stageConfig[1]!, processorCode: 'flow.extract', processorVersion: '1',
    flowDefinition: { schemaVersion: 'file-parse-tool-flow/v1', body } };
  renderWithDesign(<FileParseProfileDefinitionEditor value={value} onChange={vi.fn()} catalog={catalog} disabled />);
  await showStage('EXTRACT');
  await userEvent.click(screen.getByRole('button', { name: '查看抽取 Flow' }));
  expect(await screen.findByLabelText('节点 ID')).toBeDisabled();
  const child = screen.getByRole('button', { name: '选择节点 child SEQUENCE' });
  expect(child).toBeEnabled();
  child.focus();
  await userEvent.keyboard('{Enter}');
  expect(screen.getByLabelText('节点 ID')).toHaveValue('child');
  expect(screen.getByLabelText('节点 ID')).toBeDisabled();
  expect(screen.getByRole('button', { name: '返回配置' })).toBeEnabled();
});
async function showStage(code: FileParseStageCode) {
  if (!screen.queryByRole('region', { name: '阶段处理配置' })) {
    await userEvent.click(screen.getByRole('tab', { name: /阶段处理/ }));
  }
  const stages = within(screen.getByRole('region', { name: '阶段处理配置' }));
  const navigation = stages.queryByRole('navigation', { name: '处理阶段' });
  if (navigation) await userEvent.click(within(navigation).getByRole('button', { name: `选择${stageLabel(code)}阶段` }));
  else {
    const select = stages.getByRole('combobox', { name: '当前处理阶段' });
    fireEvent.mouseDown(select);
    await userEvent.click((await screen.findAllByText(`${fileParseStageCodes.indexOf(code) + 1}. ${stageLabel(code)}`)).at(-1)!);
  }
}

it('round-trips a reduced profile without assigning processor or parameters to an omitted stage', async () => {
  const value = fixture();
  value.stageConfig.forEach((stage, index) => { stage.weight = [10, 50, 25, 15][index]!; });
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={catalog} />);
  let result;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result).toEqual(value);
});
it('enables built-in optional stages in canonical order without adding or removing cards', async () => {
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  const value = fixture();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={catalog} />);
  await showStage('INPUT_VALIDATE');
  expect(screen.getByRole('switch', { name: '启用输入校验阶段' })).toBeChecked();
  expect(screen.getByRole('switch', { name: '启用输入校验阶段' })).toBeDisabled();
  await showStage('PREPROCESS');
  expect(screen.getByRole('switch', { name: '启用预处理阶段' })).toBeDisabled();
  await showStage('CLEAN');
  const cleaning = screen.getByRole('switch', { name: '启用清洗阶段' });
  expect(cleaning).not.toBeChecked();
  await userEvent.click(cleaning);
  let result: { stageConfig: FileParseStageDefinition[] } | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig).toEqual([
    { ...value.stageConfig[0], weight: 20 }, { ...value.stageConfig[1], weight: 20 },
    { stageCode: 'CLEAN', processorCode: 'registered.CLEAN', processorVersion: '2', routePolicyCode: 'local-only-v1', skipped: false, safeParameters: {}, weight: 20 },
    { ...value.stageConfig[2], weight: 20 }, { ...value.stageConfig[3], weight: 20 }
  ]);
  expect(result!.stageConfig.reduce((sum, item) => sum + item.weight, 0)).toBe(100);
  await userEvent.click(cleaning);
  expect(cleaning).not.toBeChecked();
  await act(async () => { result = await ref.current!.validate(); });
  expect(result).toEqual(value);
});

it('retains an unfinished row for a newly enabled stage and opens its collapsed panel on validation', async () => {
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  const user = userEvent.setup();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={fixture()} onChange={vi.fn()} catalog={catalog} />);
  await showStage('CLEAN');
  await user.click(screen.getByRole('switch', { name: '启用清洗阶段' }));
  const cleaning = within(screen.getByRole('region', { name: '清洗阶段' }));
  expect(cleaning.getByRole('combobox', { name: '处理器' })).toBeEnabled();
  await user.click(cleaning.getByText('安全参数'));
  await user.click(cleaning.getByRole('button', { name: '新增参数' }));
  await user.type(cleaning.getByLabelText('CLEAN 参数值 1'), 'retain-me');
  await user.click(cleaning.getByText('安全参数'));
  await showStage('EXTRACT');
  await act(async () => { await expect(ref.current!.validate()).rejects.toThrow('请输入配置 key'); });
  await waitFor(() => expect(cleaning.getByLabelText('CLEAN 参数键 1')).toBeVisible());
  expect(cleaning.getByLabelText('CLEAN 参数值 1')).toHaveValue('retain-me');
  await user.type(cleaning.getByLabelText('CLEAN 参数键 1'), 'mode');
  let result: FileParseProfileDefinitionFormValue | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.find(stage => stage.stageCode === 'CLEAN')?.safeParameters).toEqual({ mode: 'retain-me' });
});

it('restores optional stage parameters and unfinished drafts after switching off and on', async () => {
  const value = fixture();
  value.stageConfig.splice(2, 0, {
    stageCode: 'CLEAN', processorCode: 'registered.CLEAN', processorVersion: '2', routePolicyCode: 'local',
    weight: 20, skipped: false, safeParameters: { custom: 'keep-me' }
  });
  value.stageConfig.forEach(stage => { stage.weight = 20; });
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={catalog} />);
  await showStage('CLEAN');
  await userEvent.click(screen.getByRole('switch', { name: '启用清洗阶段' }));
  let result: { stageConfig: FileParseStageDefinition[] } | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.map(stage => stage.stageCode)).toEqual(codes);
  await userEvent.click(screen.getByRole('switch', { name: '启用清洗阶段' }));
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.find(stage => stage.stageCode === 'CLEAN')).toMatchObject({ safeParameters: { custom: 'keep-me' }, weight: 20, skipped: false });

  const cleaning = within(screen.getByRole('region', { name: '清洗阶段' }));
  await userEvent.click(cleaning.getByText('安全参数'));
  await userEvent.click(cleaning.getByRole('button', { name: '新增参数' }));
  await userEvent.click(screen.getByRole('switch', { name: '启用清洗阶段' }));
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.map(stage => stage.stageCode)).toEqual(codes);
  await userEvent.click(screen.getByRole('switch', { name: '启用清洗阶段' }));
  await showStage('EXTRACT');
  await act(async () => { await expect(ref.current!.validate()).rejects.toThrow(); });
  expect(screen.getByRole('region', { name: '清洗阶段' })).toBeVisible();
});

it('keeps an existing skipped stage unchanged until explicitly enabled', async () => {
  const value = fixture();
  value.stageConfig.splice(2, 0, {
    stageCode: 'CLEAN', processorCode: 'registered.CLEAN', processorVersion: '2', routePolicyCode: 'local',
    weight: 0, skipped: true, safeParameters: { marker: 'retained' }
  });
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={catalog} />);
  await showStage('CLEAN');
  const toggle = screen.getByRole('switch', { name: '启用清洗阶段' });
  expect(toggle).not.toBeChecked();
  let result: { stageConfig: FileParseStageDefinition[] } | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result).toEqual(value);
  await userEvent.click(toggle);
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.find(stage => stage.stageCode === 'CLEAN')).toMatchObject({ skipped: false, weight: 20, safeParameters: { marker: 'retained' } });
});

it('can disable an optional non-skippable processor by omitting its stage', async () => {
  const value = fixture();
  const nonSkippableCatalog: FileParseCapabilityCatalog = { ...catalog, processors: [...catalog.processors, {
    stageCode: 'NORMALIZE', processorCode: 'registered.NORMALIZE', processorVersion: '1', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: false
  }] };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={nonSkippableCatalog} />);
  await showStage('NORMALIZE');
  const toggle = screen.getByRole('switch', { name: '启用归一化阶段' });
  await userEvent.click(toggle);
  let result: { stageConfig: FileParseStageDefinition[] } | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.find(stage => stage.stageCode === 'NORMALIZE')).toMatchObject({ skipped: false, weight: 20 });
  await userEvent.click(toggle);
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.map(stage => stage.stageCode)).toEqual(codes);
});

it('preserves configured weights when selecting another processor without changing stage activation', async () => {
  const value = fixture();
  value.stageConfig.forEach((stage, index) => { stage.weight = [10, 50, 25, 15][index]!; });
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  const extendedCatalog: FileParseCapabilityCatalog = { ...catalog, processors: [...catalog.processors, {
    stageCode: 'EXTRACT', processorCode: 'registered.alternate', processorVersion: '4', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: false
  }] };
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={extendedCatalog} />);
  await showStage('EXTRACT');
  const selector = screen.getByText('registered.EXTRACT@2').closest('.ant-select')!.querySelector('input')!;
  fireEvent.mouseDown(selector);
  await userEvent.click((await screen.findAllByText('registered.alternate@4')).at(-1)!);
  let result: { stageConfig: FileParseStageDefinition[] } | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.map(stage => stage.weight)).toEqual([10, 50, 25, 15]);
  expect(result!.stageConfig[1]).toMatchObject({ processorCode: 'registered.alternate', processorVersion: '4', safeParameters: value.stageConfig[1]!.safeParameters });
});

vi.mock('@antv/x6',()=>({Shape:{HTML:{register(){}}},Graph:class {static registerNode(){} on(){} dispose(){} fromJSON(){} resize(){} getCells(){return [];} getCellById(){return undefined;} addNode(){return {setData(){},isNode(){return true;},size(){}};} addEdge(){} zoom(){return 1;} zoomToFit(){} centerCell(){}}}));
vi.mock('../../shared/api/fileParsingToolFlowApi',()=>({
 listFileParseTools:vi.fn(async()=>({items:[],total:0,pageNo:1,pageSize:100,totalPages:0,hasNext:false})),
 listFileParseExpressionProviders:vi.fn(async()=>[]),listFileParseFlowStageSchemas:vi.fn(async()=>[]),previewFileParseToolFlow:vi.fn()
}));
it('validates the actual Flow editor draft and blocks incomplete inputs while retaining ordinary stage parameters',async()=>{
 const {createFlowNode}=await import('../../features/file-parsing/tool-flow/fileParseToolFlowModel');
 const value=fixture();const flow={schemaVersion:'file-parse-tool-flow/v1' as const,body:createFlowNode('TOOL','read')};
 const stages:FileParseStageDefinition[]=value.stageConfig.map(stage=>stage.stageCode==='EXTRACT'?{...stage,processorCode:'flow.extract',processorVersion:'1',safeParameters:{contract:{}},flowDefinition:flow}:stage);
 const flowCatalog={...catalog,processors:[...catalog.processors,{stageCode:'EXTRACT' as const,processorCode:'flow.extract',processorVersion:'1',allowedTargets:['IN_PROCESS' as const],safeParameterSchema:{type:'object',properties:{flow:{type:'object'},contract:{type:'object'}},required:['flow'],additionalProperties:false},skippable:false}]};
 const ref=createRef<FileParseProfileDefinitionEditorHandle>();renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={{...value,stageConfig:stages}} onChange={vi.fn()} catalog={flowCatalog}/>);
 let result:FileParseStageDefinition[]|undefined;await act(async()=>{result=(await ref.current!.validate()).stageConfig;});
 expect(result?.find(stage=>stage.stageCode==='EXTRACT')?.flowDefinition).toEqual(flow);
 await showStage('EXTRACT');
 await userEvent.click(screen.getByRole('button',{name:'编排抽取 Flow'}));
 fireEvent.change(await screen.findByLabelText('节点 ID'),{target:{value:''}});
 await userEvent.click(screen.getByRole('button',{name:'返回配置'}));
 await userEvent.click(screen.getByRole('tab', { name: /质量与留存/ }));
 await act(async()=>{await expect(ref.current!.validate()).rejects.toThrow();});
 expect(screen.getByLabelText('节点 ID')).toHaveValue('');
 await waitFor(() => expect(screen.getByLabelText('节点 ID')).toBeVisible());
});

it('locates the exact processor stage and explains missing required parameters without inserting values', async () => {
  const value = fixture();
  value.stageConfig[1] = { ...value.stageConfig[1]!, processorCode: 'builtin.document-multimodal-ai-extract-v1', processorVersion: '1', safeParameters: {} };
  const requiredSchema = { type: 'object', additionalProperties: false,
    properties: { aiUseCaseCode: { type: 'string' }, outputSchema: { type: 'object' } }, required: ['aiUseCaseCode', 'outputSchema'] };
  const schemaCatalog = { ...catalog, processors: catalog.processors.map(processor => processor.stageCode === 'EXTRACT'
    ? { ...processor, processorCode: 'builtin.document-multimodal-ai-extract-v1', processorVersion: '1', safeParameterSchema: requiredSchema }
    : { ...processor, safeParameterSchema: { type: 'object' } }) };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={schemaCatalog} />);
  await userEvent.click(screen.getByRole('tab', { name: /质量与留存/ }));
  await act(async () => { await expect(ref.current!.validate()).rejects.toThrow(/EXTRACT.*builtin.document-multimodal-ai-extract-v1@1.*aiUseCaseCode.*outputSchema/); });
  expect(screen.getByRole('region', { name: '抽取阶段' })).toBeVisible();
  expect(screen.getByText(/必填参数.*aiUseCaseCode.*outputSchema/)).toBeVisible();
  expect(value.stageConfig[1]!.safeParameters).toEqual({});
});

it('uses shared basic Schema diagnostics for types and preserves user parameter values', async () => {
  const value = fixture();
  value.stageConfig[1]!.safeParameters = { aiUseCaseCode: 123, outputSchema: [] };
  const schemaCatalog = { ...catalog, processors: catalog.processors.map(processor => ({ ...processor,
    safeParameterSchema: processor.stageCode === 'EXTRACT' ? { type: 'object', properties: {
      aiUseCaseCode: { type: 'string' }, outputSchema: { type: 'object' }
    }, required: ['aiUseCaseCode', 'outputSchema'] } : { type: 'object' }
  })) };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={schemaCatalog} />);
  await act(async () => { await expect(ref.current!.validate()).rejects.toThrow(/EXTRACT.*类型必须为 string.*类型必须为 object/); });
  expect(screen.getByRole('region', { name: '抽取阶段' })).toBeVisible();
  expect(value.stageConfig[1]!.safeParameters).toEqual({ aiUseCaseCode: 123, outputSchema: [] });
});

it('keeps an inactive stage draft without requiring its execution parameters', async () => {
  const value = fixture();
  value.stageConfig.splice(2, 0, { stageCode: 'CLEAN', processorCode: 'registered.CLEAN', processorVersion: '2',
    routePolicyCode: 'local', weight: 0, skipped: true, safeParameters: { unfinished: 'retain' } });
  const schemaCatalog = { ...catalog, processors: catalog.processors.map(processor => ({ ...processor,
    safeParameterSchema: processor.stageCode === 'CLEAN' ? { type: 'object', required: ['executionOnly'] } : { type: 'object' }
  })) };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={schemaCatalog} />);
  let result: FileParseProfileDefinitionFormValue | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig.find(stage => stage.stageCode === 'CLEAN'))
    .toMatchObject({ skipped: true, safeParameters: { unfinished: 'retain' } });
});

it('returns explicitly supplied valid parameters without adding defaults', async () => {
  const value = fixture();
  value.stageConfig[1]!.safeParameters = { aiUseCaseCode: 'explicit-user-choice', outputSchema: { type: 'object' } };
  const schemaCatalog = { ...catalog, processors: catalog.processors.map(processor => ({ ...processor,
    safeParameterSchema: processor.stageCode === 'EXTRACT' ? { type: 'object', additionalProperties: false,
      properties: { aiUseCaseCode: { type: 'string' }, outputSchema: { type: 'object' } }, required: ['aiUseCaseCode', 'outputSchema']
    } : { type: 'object' }
  })) };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={schemaCatalog} />);
  let result: FileParseProfileDefinitionFormValue | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig[1]!.safeParameters).toEqual(value.stageConfig[1]!.safeParameters);
});

it.each([
  { types: ['string', 'number'], choice: 42 },
  { types: ['integer', 'number'], choice: 1.5 }
])('retains a valid registered processor type union in the actual definition editor: %j', async ({ types, choice }) => {
  const value = fixture();
  value.stageConfig[1]!.safeParameters = { choice };
  const unionCatalog = { ...catalog, processors: catalog.processors.map(processor => ({ ...processor,
    safeParameterSchema: processor.stageCode === 'EXTRACT' ? { type: 'object', properties: { choice: { type: types } }, required: ['choice'] } : { type: 'object' }
  })) };
  const ref = createRef<FileParseProfileDefinitionEditorHandle>();
  renderWithDesign(<FileParseProfileDefinitionEditor ref={ref} value={value} onChange={vi.fn()} catalog={unionCatalog} />);
  let result: FileParseProfileDefinitionFormValue | undefined;
  await act(async () => { result = await ref.current!.validate(); });
  expect(result!.stageConfig[1]!.safeParameters).toEqual({ choice });
});


it('loads global Flow catalogs on demand and shares their pending and successful reads across stages in one editor', async () => {
  vi.spyOn(Grid, 'useBreakpoint').mockReturnValue({ md: true });
  const { createFlowNode } = await import('../../features/file-parsing/tool-flow/fileParseToolFlowModel');
  const value = fixture();
  value.stageConfig = value.stageConfig.map(stage => ['INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE'].includes(stage.stageCode) ? {
    ...stage, processorCode: `flow.${stage.stageCode.toLowerCase().replace(/_/g, '-')}`, processorVersion: '1',
    safeParameters: {}, flowDefinition: { schemaVersion: 'file-parse-tool-flow/v1', body: createFlowNode('SEQUENCE', 'root') }
  } : stage);
  let finishSchemas!: (value: Awaited<ReturnType<typeof flowApi.listFileParseFlowStageSchemas>>) => void;
  let finishProviders!: (value: Awaited<ReturnType<typeof flowApi.listFileParseExpressionProviders>>) => void;
  vi.mocked(flowApi.listFileParseTools).mockClear();
  vi.mocked(flowApi.listFileParseFlowStageSchemas).mockClear().mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof flowApi.listFileParseFlowStageSchemas>>>(resolve => { finishSchemas = resolve; }));
  vi.mocked(flowApi.listFileParseExpressionProviders).mockClear().mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof flowApi.listFileParseExpressionProviders>>>(resolve => { finishProviders = resolve; }));
  renderWithDesign(<FileParseProfileDefinitionEditor value={value} onChange={vi.fn()} catalog={catalog} />);
  expect(flowApi.listFileParseFlowStageSchemas).not.toHaveBeenCalled();
  expect(flowApi.listFileParseExpressionProviders).not.toHaveBeenCalled();

  async function openFlow(stageCode: FileParseStageCode) {
    await showStage(stageCode);
    const stage = within(screen.getByRole('region', { name: `${stageLabel(stageCode)}阶段` }));
    await userEvent.click(stage.getByRole('button', { name: `编排${stageLabel(stageCode)} Flow` }));
    // rc-dialog reuses its generated title ID in tests, so select our stage title.
    const title = await screen.findByText(`Flow 编排 · ${stageLabel(stageCode)}`);
    await waitFor(() => expect(title).toBeVisible());
    const dialog = within(title.closest<HTMLElement>('[role="dialog"]')!);
    await dialog.findByRole('textbox', { name: '节点 ID' });
    return dialog;
  }

  const extract = await openFlow('EXTRACT');
  await userEvent.click(extract.getByRole('button', { name: '返回配置' }));
  const input = await openFlow('INPUT_VALIDATE');
  expect(flowApi.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(1);
  expect(flowApi.listFileParseExpressionProviders).toHaveBeenCalledTimes(1);
  expect(flowApi.listFileParseTools).toHaveBeenCalledTimes(2);
  expect(flowApi.listFileParseTools).toHaveBeenCalledWith('EXTRACT', 1, expect.any(AbortSignal));
  expect(flowApi.listFileParseTools).toHaveBeenCalledWith('INPUT_VALIDATE', 1, expect.any(AbortSignal));

  await act(async () => { finishSchemas([]); finishProviders([]); });
  await userEvent.click(input.getByRole('button', { name: '返回配置' }));
  await openFlow('BUSINESS_VALIDATE');
  expect(flowApi.listFileParseTools).toHaveBeenCalledTimes(3);
  expect(flowApi.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(1);
  expect(flowApi.listFileParseExpressionProviders).toHaveBeenCalledTimes(1);
});
