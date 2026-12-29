import { IntegerFormItem } from '../../../shared/design/IntegerFormItem';
import { keepRequiredOnCombobox } from '../../../shared/design/keepRequiredOnCombobox';
import { literalEntry, schemaEntryIssues } from '../../../shared/ui/JsonEditor/jsonSchemaEditorModel';
import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import { type FileParseFlowAuthoringContext } from '../tool-flow/FileParseStageFlowAuthoring';
import type { FileParseToolFlowEditorHandle } from '../tool-flow/FileParseToolFlowEditor';
import { createFlowNode } from '../tool-flow/fileParseToolFlowModel';
import { FileParseFlowAuthoringResourcesProvider } from '../tool-flow/FileParseFlowAuthoringResources';
import { Form, InputNumber, Select, Switch, Typography } from 'antd';
import type { ReactNode } from 'react';
import { FileParseProfileStageCard } from './FileParseProfileStageCard';
import { FileParseProfileStageNavigation } from './FileParseProfileStageNavigation';
import { FileParseProfileSections, FileParseProfileNavigation, profilePageForField, type FileParseProfileEditorPage } from './FileParseProfileNavigation';
import type { FormInstance } from 'antd/es/form';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState
} from 'react';

import type {
  FileParseCapabilityCatalog,
  FileParseJsonObject,
  FileParseStageCode,
  FileParseStageDefinition
} from '../../../entities/file-parsing/types';
import { fileParseStageCodes } from '../../../entities/file-parsing/types';
import {
  JsonObjectEditor,
  type JsonObjectEditorHandle,
  type JsonObjectIssue
} from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import {
  NON_SKIPPABLE_STAGES,
  REQUIRED_STAGES,
  createStageDefinition,
  bytesToMb,
  contentTypeSelectOptions,
  findProcessorOption,
  isFlowHost,
  type FileParseProfileDefinitionFormValue,
  mbToBytes,
  profileLimits,
  parseProcessorKey,
  processorsForStage,
  stageLabel,
  stageWeightTotal,
  withAutoAllocatedWeights
} from './fileParseProfileEditorOptions';

const minSizeMb = bytesToMb(1);
const maxSizeMb = bytesToMb(profileLimits.maxBytes);
const fullWidth = { style: { width: '100%' } };

export type FileParseProfileDefinitionEditorHandle = {
  validate: () => Promise<FileParseProfileDefinitionFormValue>;
};

export type FileParseProfileDefinitionEditorProps = {
  value: FileParseProfileDefinitionFormValue;
  onChange: (value: FileParseProfileDefinitionFormValue) => void;
  onEdit?: () => void;
  catalog?: FileParseCapabilityCatalog;
  disabled?: boolean;
  authoringContext?: FileParseFlowAuthoringContext;
  page?: FileParseProfileEditorPage;
  onPageChange?: (page: FileParseProfileEditorPage) => void;
  showNavigation?: boolean;
  inputHeader?: ReactNode;
  sectionNavigation?: 'tabs' | 'content';
};

type StageFormRow = {
  stageCode: FileParseStageCode;
  processorCode: string;
  processorVersion: string;
  routePolicyCode: string;
  weight: number;
  skipped: boolean;
};

type DefinitionFormFields = {
  allowedContentTypes: string[];
  maxBytesMb: number;
  maxPages: number;
  maxPixelsPerPage: number;
  stages: Partial<Record<FileParseStageCode, StageFormRow>>;
  minQualityScore: number;
  reviewRequired: boolean;
  intermediateDays: number;
};

export const FileParseProfileDefinitionEditor = forwardRef<
  FileParseProfileDefinitionEditorHandle,
  FileParseProfileDefinitionEditorProps
>(function FileParseProfileDefinitionEditor({
  value,
  onChange,
  onEdit,
  catalog,
  authoringContext,
  page, onPageChange, showNavigation = true, inputHeader, sectionNavigation,
  disabled = false
}, ref) {
  const [form] = Form.useForm<DefinitionFormFields>();
  const [localPage, setLocalPage] = useState<FileParseProfileEditorPage>('input');
  const currentPage = page ?? localPage;
  const [selectedStage, setSelectedStage] = useState<FileParseStageCode>('INPUT_VALIDATE');
  function changePage(next: FileParseProfileEditorPage) { setLocalPage(next); onPageChange?.(next); }
  const [parameterPanels, setParameterPanels] = useState<Partial<Record<FileParseStageCode, boolean>>>({});
  const [parameterIssue, setParameterIssue] = useState<{ code: FileParseStageCode; issue: JsonObjectIssue }>();
  const [invalidField, setInvalidField] = useState<Array<string | number>>();
  function showParameters(code: FileParseStageCode, expanded: boolean) {
    setParameterPanels(current => ({ ...current, [code]: expanded }));
  }
  function locate(next: FileParseProfileEditorPage, code?: FileParseStageCode, parameters = false) {
    changePage(next);
    if (code) setSelectedStage(code);
    if (code && parameters) showParameters(code, true);
  }
  useEffect(() => {
    if (!invalidField || disabled) return;
    const frame = requestAnimationFrame(() => {
      form.scrollToField(invalidField, { focus: true, block: 'center' });
      setInvalidField(undefined);
    });
    return () => cancelAnimationFrame(frame);
  }, [disabled, form, invalidField]);

  const [outputSchema, setOutputSchema] = useState<FileParseJsonObject>(value.outputSchema);
  const [stageParameters, setStageParameters] = useState<Partial<Record<FileParseStageCode, FileParseJsonObject>>>(
    () => Object.fromEntries(value.stageConfig.map((stage) => [stage.stageCode, isFlowHost(stage.stageCode,stage.processorCode,stage.processorVersion) ? Object.fromEntries(Object.entries(stage.safeParameters).filter(([key])=>key!=='flow')) : stage.safeParameters]))
  );
  const [flows,setFlows] = useState<Partial<Record<FileParseStageCode,FileParseFlowDefinition>>>(()=>Object.fromEntries(value.stageConfig.filter(stage=>stage.flowDefinition).map(stage=>[stage.stageCode,stage.flowDefinition])));
  const flowRefs=useRef<Partial<Record<FileParseStageCode,FileParseToolFlowEditorHandle|null>>>({});
  const [configuredCodes, setConfiguredCodes] = useState(() => value.stageConfig.map((stage) => stage.stageCode));
  const [initializedCodes, setInitializedCodes] = useState(() => new Set(configuredCodes));
  const outputSchemaRef = useRef<JsonObjectEditorHandle>(null);
  const stageParameterRefs = useRef<Partial<Record<FileParseStageCode, JsonObjectEditorHandle | null>>>({});
  const watchedStages = Form.useWatch('stages', form) as DefinitionFormFields['stages'] | undefined;
  const watchedContentTypes = Form.useWatch('allowedContentTypes', form) as string[] | undefined;
  const contentTypeOptions = useMemo(
    () => contentTypeSelectOptions(catalog, watchedContentTypes ?? value.inputPolicy.allowedContentTypes),
    [catalog, value.inputPolicy.allowedContentTypes, watchedContentTypes]
  );

  useImperativeHandle(ref, () => ({
    async validate() {
      setParameterIssue(undefined);
      let result: FileParseProfileDefinitionFormValue;
      try {
        result = await collectValidatedDefinition(form, outputSchemaRef, stageParameterRefs, stageParameters, configuredCodes, catalog, locate);
      } catch (failure) {
        if (failure && typeof failure === 'object' && 'errorFields' in failure) {
          const name = (failure as { errorFields?: Array<{ name: Array<string | number> }> }).errorFields?.[0]?.name;
          if (name) {
            const target = profilePageForField(name);
            locate(target.page, fileParseStageCodes.find(code => code === target.stageCode));
            setInvalidField(name);
          }
        }
        throw failure;
      }
      const definition = {
        ...result,
        stageConfig: result.stageConfig.map((stage) => isFlowHost(stage.stageCode, stage.processorCode, stage.processorVersion) ? {
          ...stage,
          flowDefinition: (!stage.skipped ? flowRefs.current[stage.stageCode]?.validate() : undefined)
            ?? flows[stage.stageCode] ?? emptyFlow()
        } : stage)
      };
      for (const stage of definition.stageConfig) {
        if (stage.skipped) continue;
        const processor = findProcessorOption(catalog, stage.stageCode, stage.processorCode, stage.processorVersion);
        if (!processor) continue;
        const parameters = isFlowHost(stage.stageCode, stage.processorCode, stage.processorVersion)
          ? { ...stage.safeParameters, flow: stage.flowDefinition } : stage.safeParameters;
        const issues = schemaEntryIssues(processor.safeParameterSchema, literalEntry(parameters));
        if (issues.length) {
          setParameterIssue({ code: stage.stageCode, issue: issues[0] });
          locate('stages', stage.stageCode, true);
          throw new Error(`${stageLabel(stage.stageCode)}（${stage.stageCode}）处理器 ${stage.processorCode}@${stage.processorVersion} 安全参数不符合要求：${issues.map(issue => issue.message).join('；')}`);
        }
      }
      return definition;
    }
  }));

  function applyWeights(stages: StageFormRow[]): StageFormRow[] {
    return withAutoAllocatedWeights(stages);
  }

  function publish(
    fields: DefinitionFormFields,
    nextOutputSchema: FileParseJsonObject,
    nextStageParameters: Partial<Record<FileParseStageCode, FileParseJsonObject>>,
    codes = configuredCodes
  ) {
    const weightedStages = stagesFromFields(fields, codes);
    onChange({
      inputPolicy: {
        allowedContentTypes: normalizeContentTypes(fields.allowedContentTypes),
        maxBytes: mbToBytes(Number(fields.maxBytesMb) || 0),
        maxPages: Number(fields.maxPages) || 0,
        maxPixelsPerPage: Number(fields.maxPixelsPerPage) || 0
      },
      stageConfig: mergeStagesFromForm(weightedStages, nextStageParameters).map(stage=>isFlowHost(stage.stageCode,stage.processorCode,stage.processorVersion)?{...stage,flowDefinition:flows[stage.stageCode]??emptyFlow()}:stage),
      outputSchema: nextOutputSchema,
      qualityPolicy: {
        minQualityScore: Number(fields.minQualityScore) || 0
      },
      reviewPolicy: {
        required: Boolean(fields.reviewRequired)
      },
      retentionPolicy: {
        intermediateDays: Number(fields.intermediateDays) || 0
      }
    });
  }

  function handleFormValuesChange(_: unknown, allValues: DefinitionFormFields) {
    publish(allValues, outputSchema, stageParameters);
  }

  function handleOutputSchemaChange(next: FileParseJsonObject) {
    setOutputSchema(next);
    publish(form.getFieldsValue(true), next, stageParameters);
  }

  function handleStageParametersChange(stageCode: FileParseStageCode, next: FileParseJsonObject) {
    const nextParameters = { ...stageParameters, [stageCode]: next };
    setStageParameters(nextParameters);
    publish(form.getFieldsValue(true), outputSchema, nextParameters);
  }

  function handleEnabledChange(stageCode: FileParseStageCode, enabled: boolean) {
    if (disabled || REQUIRED_STAGES.has(stageCode)) return;
    if (enabled && processorsForStage(catalog, stageCode).length === 0) return;
    setParameterIssue(undefined);
    onEdit?.();
    const fields = form.getFieldsValue(true);
    const current = fields.stages?.[stageCode] ?? createStageDefinition(stageCode, catalog);
    const stages = { ...fields.stages, [stageCode]: { ...current, skipped: false } };
    const codes = enabled
      ? fileParseStageCodes.filter((code) => code === stageCode || configuredCodes.includes(code))
      : configuredCodes.filter((code) => code !== stageCode);
    const weightedStages = applyWeights(stagesFromFields({ ...fields, stages }, codes));
    const nextStages = { ...stages, ...stageRecord(weightedStages) };
    form.setFieldValue('stages', nextStages);
    setConfiguredCodes(codes);
    setInitializedCodes((currentCodes) => new Set([...currentCodes, stageCode]));
    publish({ ...fields, stages: nextStages }, outputSchema, stageParameters, codes);
  }

  function handleProcessorChange(stageCode: FileParseStageCode, nextKey: string) {
    setParameterIssue(undefined);
    const parsed = parseProcessorKey(nextKey);
    if (!parsed) {
      return;
    }
    const stages = [...stagesFromFields(form.getFieldsValue(true), configuredCodes)];
    const index = configuredCodes.indexOf(stageCode);
    const current = stages[index];
    if (!current) {
      return;
    }
    const option = findProcessorOption(catalog, stageCode, parsed.processorCode, parsed.processorVersion);
    const nextSkipped = current.skipped && Boolean(option?.skippable) && !NON_SKIPPABLE_STAGES.has(stageCode);
    stages[index] = {
      ...current,
      processorCode: parsed.processorCode,
      processorVersion: parsed.processorVersion,
      skipped: nextSkipped
    };
    const weightedStages = nextSkipped === current.skipped ? stages : applyWeights(stages);
    const nextStages = { ...form.getFieldsValue(true).stages, ...stageRecord(weightedStages) };
    form.setFieldValue('stages', nextStages);
    publish({ ...form.getFieldsValue(true), stages: nextStages }, outputSchema, stageParameters);
  }

  function enabled(stageCode: FileParseStageCode) { return configuredCodes.includes(stageCode) && !(watchedStages?.[stageCode]?.skipped ?? value.stageConfig.find(stage => stage.stageCode === stageCode)?.skipped ?? false); }

  return (
    <FileParseFlowAuthoringResourcesProvider>
    <div className="file-parse-profile-editor">
    <Form
      scrollToFirstError={{ focus: true }} form={form}
      layout="vertical"
      disabled={disabled}
      onValuesChange={handleFormValuesChange}
      initialValues={toFormFields(value)}
    >
      <FileParseProfileSections navigation={sectionNavigation} page={currentPage} onChange={changePage}>
        <section hidden={currentPage !== 'input'} aria-label="输入策略配置">
          {inputHeader}
          <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0 }}>输入策略</Typography.Title>
          <Form.Item
            name="allowedContentTypes"
            label="允许的内容类型"
            rules={[{ required: true, type: 'array', min: 1, message: '至少选择一种内容类型' }]}
            extra="仅可选择已注册 InputAdapter 支持的 MIME"
          >
            <Select ref={keepRequiredOnCombobox} style={{ width: '100%' }} notFoundContent="暂无可选项"
              mode="multiple"
              options={contentTypeOptions}
              placeholder="选择内容类型"
              optionFilterProp="label"
            />
          </Form.Item>
          <div style={{ display: 'flex', flexWrap: 'wrap', width: '100%', gap: 16 }}>
            <Form.Item
              name="maxBytesMb"
              label="最大文件大小 (MB)"
              rules={[{
                required: true,
                type: 'number',
                min: minSizeMb,
                max: maxSizeMb,
                message: `请输入 1 字节至 ${maxSizeMb} MB 的文件大小`
              }]}
              style={{ minWidth: 0, flex: '1 1 180px' }}
            >
              <InputNumber inputMode="decimal" aria-valuemin={minSizeMb} aria-valuemax={maxSizeMb} step={0.5} {...fullWidth} />
            </Form.Item>
            <IntegerFormItem
              name="maxPages"
              label="最大页数"
              max={profileLimits.maxPages}
              style={{ minWidth: 0, flex: '1 1 140px' }}
              inputProps={fullWidth}
            />
            <IntegerFormItem
              name="maxPixelsPerPage"
              label="单页最大像素"
              max={profileLimits.maxPixelsPerPage}
              style={{ minWidth: 0, flex: '1 1 180px' }}
              inputProps={fullWidth}
            />
          </div>
        </section>

        <section hidden={currentPage !== 'stages'} aria-label="阶段处理配置">
          <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0, marginBottom: 0 }}>
            阶段配置
          </Typography.Title>
          <Typography.Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 12 }}>
            阶段已按依赖顺序内置，开启需要的可选阶段即可配置。必选阶段保持启用，进度权重自动分配（合计 100%）。
          </Typography.Paragraph>
          <div className="file-parse-profile-stage-layout">
            <FileParseProfileStageNavigation selected={selectedStage} onSelect={setSelectedStage} enabled={enabled} onToggle={handleEnabledChange} catalog={catalog} disabled={disabled} />
            <div style={{ minWidth: 0 }}>
            {fileParseStageCodes.map((stageCode, index) => (
              <div key={stageCode} hidden={selectedStage !== stageCode}><FileParseProfileStageCard
                key={stageCode}
                index={index}
                stageCode={stageCode}
                catalog={catalog}
                disabled={disabled}
                enabled={enabled(stageCode)}
                initialized={initializedCodes.has(stageCode)}
                weight={watchedStages?.[stageCode]?.weight ?? value.stageConfig.find((stage) => stage.stageCode === stageCode)?.weight ?? 0}
                parameters={stageParameters[stageCode]}
                parametersOpen={parameterPanels[stageCode]}
                onParametersOpen={expanded => showParameters(stageCode, expanded)}
                flow={flows[stageCode]}
                flowRef={handle=>{flowRefs.current[stageCode]=handle;}}
                authoringContext={authoringContext}
                onFlowChange={next=>{setFlows(current=>({...current,[stageCode]:next}));onEdit?.();const fields=form.getFieldsValue(true);const stages=mergeStagesFromForm(stagesFromFields(fields,configuredCodes),stageParameters);onChange({...value,stageConfig:stages.map(stage=>isFlowHost(stage.stageCode,stage.processorCode,stage.processorVersion)?{...stage,flowDefinition:stage.stageCode===stageCode?next:flows[stage.stageCode]??emptyFlow()}:stage)});}}
                parameterIssue={parameterIssue?.code === stageCode ? parameterIssue.issue : undefined}
                onEdit={() => { setParameterIssue(undefined); onEdit?.(); }}
                onFlowInvalid={() => locate('stages', stageCode)}
                onParametersChange={(next) => handleStageParametersChange(stageCode, next)}
                onProcessorChange={(nextKey) => handleProcessorChange(stageCode, nextKey)}
                parameterRef={(handle) => {
                  stageParameterRefs.current[stageCode] = handle;
                }}
              /></div>
            ))}
            </div>
          </div>
        </section>

        <section hidden={currentPage !== 'output'} aria-label="输出结构配置">
          <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0 }}>输出 Schema</Typography.Title>
          {disabled && (
            <pre aria-label="输出 Schema JSON" style={{ margin: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
              {JSON.stringify(outputSchema, null, 2)}
            </pre>
          )}
          <div hidden={disabled}>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
              用键值编辑器维护输出 JSON Schema 对象。
            </Typography.Paragraph>
            <JsonObjectEditor
              ref={outputSchemaRef}
              value={outputSchema}
              onEdit={onEdit}
              onChange={handleOutputSchemaChange}
              disabled={disabled}
              addButtonLabel="新增 Schema 字段"
              emptyText="暂无输出 Schema 字段"
              ariaLabelPrefix="输出 Schema"
            />
          </div>
        </section>

        <section hidden={currentPage !== 'quality'} aria-label="质量与留存配置">
          <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0 }}>质量与人审</Typography.Title>
          <div style={{ display: 'flex', flexWrap: 'wrap', width: '100%', gap: 16 }}>
            <IntegerFormItem
              name="minQualityScore"
              label="最低质量分"
              min={0}
              max={profileLimits.maxQualityScore}
              style={{ minWidth: 0, flex: '1 1 160px' }}
              inputProps={fullWidth}
            />
            <Form.Item
              name="reviewRequired"
              label="需要人工审核"
              valuePropName="checked"
              rules={[{ type: 'enum', enum: [true], message: '当前后端要求必须开启人工审核' }]}
              extra="当前后端校验要求必须开启人审"
              style={{ minWidth: 0, flex: '1 1 180px' }}
            >
              <Switch checkedChildren="是" unCheckedChildren="否" />
            </Form.Item>
          </div>

          <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0 }}>留存策略</Typography.Title>
          <div style={{ display: 'flex', flexWrap: 'wrap', width: '100%', gap: 16 }}>
            <IntegerFormItem
              name="intermediateDays"
              label="中间产物保留天数"
              max={profileLimits.intermediateDays}
              style={{ minWidth: 0, flex: '1 1 180px' }}
              inputProps={fullWidth}
            />
          </div>
        </section>
      </FileParseProfileSections>
    </Form>
    {showNavigation && <div className="file-parse-profile-local-navigation"><FileParseProfileNavigation page={currentPage} onChange={changePage} /></div>}
    </div>
    </FileParseFlowAuthoringResourcesProvider>
  );
});

async function collectValidatedDefinition(
  form: FormInstance<DefinitionFormFields>,
  outputSchemaRef: React.RefObject<JsonObjectEditorHandle | null>,
  stageParameterRefs: React.MutableRefObject<Partial<Record<FileParseStageCode, JsonObjectEditorHandle | null>>>,
  savedParameters: Partial<Record<FileParseStageCode, FileParseJsonObject>>,
  configuredCodes: FileParseStageCode[],
  catalog: FileParseCapabilityCatalog | undefined,
  locate: (page: FileParseProfileEditorPage, stageCode?: FileParseStageCode, parameters?: boolean) => void
): Promise<FileParseProfileDefinitionFormValue> {
  function invalid(message: string, page: FileParseProfileEditorPage = 'stages', stageCode?: FileParseStageCode): never {
    locate(page, stageCode);
    throw new Error(message);
  }
  const fields = await form.validateFields();
  const weightedStages = stagesFromFields(fields, configuredCodes);
  const draftStages = mergeStagesFromForm(weightedStages, {});
  const codes = draftStages.map((stage) => stage.stageCode);
  if (new Set(codes).size !== codes.length) invalid('阶段重复');
  for (const code of REQUIRED_STAGES) {
    if (!codes.includes(code)) invalid(`缺少必需阶段：${stageLabel(code)}`, 'stages', code);
  }
  for (let index = 0; index < codes.length; index += 1) {
    if (!fileParseStageCodes.includes(codes[index]!)
      || (index > 0 && fileParseStageCodes.indexOf(codes[index]!) <= fileParseStageCodes.indexOf(codes[index - 1]!))) {
      invalid('阶段必须按依赖顺序配置');
    }
  }
  const total = stageWeightTotal(draftStages);
  if (total !== 100) {
    invalid(`阶段权重合计必须为 100，当前为 ${total}`);
  }

  const registeredContentTypes = new Set(catalog?.contentTypes ?? []);
  const registeredRoutes = new Set((catalog?.routePolicies ?? []).map((item) => item.policyCode));

  for (const contentType of normalizeContentTypes(fields.allowedContentTypes)) {
    if (catalog && !registeredContentTypes.has(contentType)) {
      invalid(`内容类型未注册：${contentType}`, 'input');
    }
  }

  for (const stage of draftStages) {
    const processor = findProcessorOption(catalog, stage.stageCode, stage.processorCode, stage.processorVersion);
    if (catalog && !processor) {
      invalid(`${stageLabel(stage.stageCode)} 处理器未注册：${stage.processorCode}@${stage.processorVersion}`, 'stages', stage.stageCode);
    }
    if (catalog && !registeredRoutes.has(stage.routePolicyCode) && !stage.skipped) {
      invalid(`${stageLabel(stage.stageCode)} 路由策略未注册：${stage.routePolicyCode}`, 'stages', stage.stageCode);
    }
    if (!stage.skipped && (!Number.isInteger(stage.weight) || stage.weight < 1)) {
      invalid(`${stageLabel(stage.stageCode)} 未跳过时权重须为正整数`, 'stages', stage.stageCode);
    }
    if (stage.skipped && stage.weight !== 0) {
      invalid(`${stageLabel(stage.stageCode)} 已跳过时权重必须为 0`, 'stages', stage.stageCode);
    }
    if (stage.skipped && NON_SKIPPABLE_STAGES.has(stage.stageCode)) {
      invalid(`${stageLabel(stage.stageCode)} 不可跳过`, 'stages', stage.stageCode);
    }
    if (stage.skipped && processor && !processor.skippable) {
      invalid(`${stageLabel(stage.stageCode)} 所选处理器不可跳过`, 'stages', stage.stageCode);
    }
  }
  let outputSchema: FileParseJsonObject;
  try { outputSchema = outputSchemaRef.current?.validate() ?? {}; }
  catch (failure) { locate('output'); throw failure; }
  const stageParameters: Partial<Record<FileParseStageCode, FileParseJsonObject>> = {};
  for (const { stageCode } of weightedStages) {
    try { stageParameters[stageCode] = stageParameterRefs.current[stageCode]?.validate() ?? savedParameters[stageCode] ?? {}; }
    catch (failure) { locate('stages', stageCode, true); throw failure; }
  }

  return {
    inputPolicy: {
      allowedContentTypes: normalizeContentTypes(fields.allowedContentTypes),
      maxBytes: mbToBytes(Number(fields.maxBytesMb) || 0),
      maxPages: Number(fields.maxPages) || 0,
      maxPixelsPerPage: Number(fields.maxPixelsPerPage) || 0
    },
    stageConfig: mergeStagesFromForm(weightedStages, stageParameters),
    outputSchema,
    qualityPolicy: {
      minQualityScore: Number(fields.minQualityScore) || 0
    },
    reviewPolicy: {
      required: Boolean(fields.reviewRequired)
    },
    retentionPolicy: {
      intermediateDays: Number(fields.intermediateDays) || 0
    }
  };
}

function toFormFields(value: FileParseProfileDefinitionFormValue): DefinitionFormFields {
  const stages = value.stageConfig.map((stage) => ({
    stageCode: stage.stageCode,
    processorCode: stage.processorCode,
    processorVersion: stage.processorVersion,
    routePolicyCode: stage.routePolicyCode,
    weight: stage.weight,
    skipped: stage.skipped
  }));
  return {
    allowedContentTypes: [...value.inputPolicy.allowedContentTypes],
    maxBytesMb: bytesToMb(value.inputPolicy.maxBytes),
    maxPages: value.inputPolicy.maxPages,
    maxPixelsPerPage: value.inputPolicy.maxPixelsPerPage,
    stages: stageRecord(stages),
    minQualityScore: value.qualityPolicy.minQualityScore,
    reviewRequired: value.reviewPolicy.required,
    intermediateDays: value.retentionPolicy.intermediateDays
  };
}

function stageRecord(stages: StageFormRow[]): DefinitionFormFields['stages'] {
  return Object.fromEntries(stages.map((stage) => [stage.stageCode, stage]));
}

function stagesFromFields(fields: DefinitionFormFields, codes: FileParseStageCode[]): StageFormRow[] {
  return codes.map((stageCode) => ({ ...fields.stages?.[stageCode], stageCode } as StageFormRow));
}

function mergeStagesFromForm(
  formStages: StageFormRow[] | undefined,
  parameters: Partial<Record<FileParseStageCode, FileParseJsonObject>>
): FileParseStageDefinition[] {
  return (formStages ?? []).map((formStage) => {
    const stageCode = formStage.stageCode;
    return {
      stageCode,
      processorCode: formStage?.processorCode?.trim() || '',
      processorVersion: formStage?.processorVersion?.trim() || '',
      routePolicyCode: formStage?.routePolicyCode?.trim() || '',
      weight: Number(formStage?.weight) || 0,
      skipped: Boolean(formStage?.skipped),
      safeParameters: { ...(parameters[stageCode] ?? {}) }
    };
  });
}

function normalizeContentTypes(values: string[] | undefined): string[] {
  return (values ?? [])
    .map((item) => item.trim())
    .filter((item, index, list) => item !== '' && list.indexOf(item) === index);
}

const emptyFlow=():FileParseFlowDefinition=>({schemaVersion:'file-parse-tool-flow/v1',body:createFlowNode('SEQUENCE','root')});
