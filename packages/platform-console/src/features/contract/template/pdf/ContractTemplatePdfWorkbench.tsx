import { Alert, Button, Card, Empty, Input, type InputRef, InputNumber, Select, Space, Spin, Typography } from 'antd';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import type {
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  ContractTemplatePreviewJob,
  ContractTemplatePreviewResolvedField,
  JsonObject
} from '../../../../entities/contract/types';
import { focusableButton } from '../../../../shared/utils/focusableButton';
import type { ContractPdfDocumentHandle } from './pdfJsAdapter';
import { previewJobErrorMessage } from './contractTemplatePreviewModel';
import { useContractPdfZoom } from './useContractPdfZoom';
import { ContractPdfPageCanvas } from './ContractPdfPageCanvas';
import {
  createCoordinateSignField,
  deleteSignField,
  fieldsForPage,
  keywordResolvedRect,
  resolveSignerColors
} from './contractPdfEditorModel';
import {
  synchronizeSignFieldActions,
  synchronizeSignFieldForSigner,
  synchronizeSignFieldPosition
} from '../contractTemplateEditorModel';
import './ContractTemplatePdfWorkbench.css';

export type ContractTemplatePdfWorkbenchProps = {
  document?: ContractPdfDocumentHandle;
  previewJob?: ContractTemplatePreviewJob;
  previewState?: 'idle' | 'loading' | 'failed' | 'expired' | 'stale' | 'forbidden';
  signers: ContractSignerDefinition[];
  fields: ContractSignFieldDefinition[];
  sampleData?: JsonObject;
  readonly?: boolean;
  focusFieldKey?: { index: number };
  onEditFieldsJson?: () => void;
  showLifecycleActions?: boolean;
  onFieldsChange: (fields: ContractSignFieldDefinition[]) => void;
  onRefreshPreview: () => void;
  onSave: () => void;
  onValidate: () => void;
  onPublish: () => void;
};

export function ContractTemplatePdfWorkbench({
  document,
  previewJob,
  previewState = 'idle',
  signers,
  fields,
  sampleData,
  readonly = false,
  focusFieldKey,
  onEditFieldsJson,
  showLifecycleActions = true,
  onFieldsChange,
  onRefreshPreview,
  onSave,
  onValidate,
  onPublish
}: ContractTemplatePdfWorkbenchProps) {
  const [pageNo, setPageNo] = useState(1);
  const [activeField, setActiveField] = useState<HTMLElement | null>(null);
  const [advancedJson, setAdvancedJson] = useState(false);
  const signerColors = useMemo(() => resolveSignerColors(signers), [signers]);
  const page = previewJob?.pages.find((item) => item.pageNo === pageNo) ?? previewJob?.pages[0];
  const zoom = useContractPdfZoom(Number(page?.rotation === 90 || page?.rotation === 270 ? page.height : page?.width));
  // fieldKey is editable and can temporarily be empty or duplicated. It cannot identify the row being edited.
  const [selection, setSelection] = useState(0);
  const index = selection < fields.length ? selection : 0;
  const selected = fields[index];
  const keyInput = useRef<InputRef>(null);
  useEffect(() => {
    if (!focusFieldKey) return;
    setSelection(focusFieldKey.index);
    const frame = window.requestAnimationFrame(() => keyInput.current?.focus());
    return () => window.cancelAnimationFrame(frame);
  }, [focusFieldKey]);

  const keyErrorId = useId();
  const keyError = !selected || readonly ? undefined
    : !selected.fieldKey.trim() ? '请输入字段标识。'
      : fields.some((field, i) => i !== index && field.fieldKey.trim() === selected.fieldKey.trim())
        ? '标识已存在，请使用不同的名称。' : undefined;
  const resolved = selected ? keywordResolvedRect(
    selected,
    previewJob?.keywordMatches ?? [],
    previewJob?.resolvedFields ?? []
  ) : undefined;
  const selectedTargetPageNo = selectedFieldPageNo(selected, resolved);
  const selectedPageBindingRef = useRef<string>();
  const pendingLocation = useRef<{ index: number; page: number }>();
  const canJumpToField = document && selectedTargetPageNo && selectedTargetPageNo !== page?.pageNo
    && previewJob?.pages.some(item => item.pageNo === selectedTargetPageNo);

  useEffect(() => {
    const requested = pendingLocation.current;
    if (!requested) return;
    if (!document || requested.index !== index || requested.page !== page?.pageNo || requested.page !== selectedTargetPageNo) {
      pendingLocation.current = undefined;
    } else if (activeField?.isConnected) {
      pendingLocation.current = undefined;
      focusSignField(activeField);
    }
  }, [activeField, document, index, page?.pageNo, selectedTargetPageNo]);

  useEffect(() => {
    if (!selected) {
      selectedPageBindingRef.current = undefined;
      return;
    }
    if (!selectedTargetPageNo || !(previewJob?.pages ?? []).some((item) => item.pageNo === selectedTargetPageNo)) {
      return;
    }
    const binding = `${index}:${selectedTargetPageNo}`;
    if (selectedPageBindingRef.current === binding) {
      return;
    }
    selectedPageBindingRef.current = binding;
    setPageNo(selectedTargetPageNo);
  }, [index, previewJob?.pages, selected, selectedTargetPageNo]);

  function updateSelected(patch: Partial<ContractSignFieldDefinition>) {
    if (!selected) {
      return;
    }
    let next = { ...selected, ...patch };
    if (patch.signerKey !== undefined && patch.signerKey !== selected.signerKey) {
      const signer = signers.find((item) => item.signerKey === patch.signerKey);
      next = signer ? synchronizeSignFieldForSigner(next, signer) : synchronizeSignFieldActions(next, []);
    }
    onFieldsChange(fields.map((field, position) => position === index ? next : field));
  }

  function updateCoordinatePage(nextPageNo: number) {
    updateSelected({ pageNo: nextPageNo });
    setPageNo(nextPageNo);
  }

  function addCoordinateField() {
    const nextField = createCoordinateSignField({
      existingFields: fields,
      signers,
      currentPage: page?.pageNo ?? pageNo,
      preview: previewJob
    });
    onFieldsChange([...fields, nextField]);
    setSelection(fields.length);
  }

  const status = resolveStatus(previewState, previewJob);
  const canZoom = Boolean(document && page);
  const loading = previewState === 'loading';
  return (
    <div className="contract-template-pdf-workbench">
      <div className="contract-template-pdf-workbench__toolbar">
        <span role="status" aria-label="PDF 预览状态" className="contract-template-pdf-workbench__status"
          data-state={previewState}>{status}</span>
        <Button disabled={previewState === 'forbidden'} aria-busy={loading}
          {...focusableButton(loading || previewState === 'forbidden', onRefreshPreview)}>刷新 PDF 预览</Button>
        <Space.Compact>
          <Button disabled={!canZoom} {...focusableButton(!canZoom || zoom.percent <= zoom.minimum, zoom.zoomOut)}>缩小</Button>
          <Button disabled={!canZoom} onClick={zoom.actualSize} title="恢复原始大小" aria-label={`${zoom.percent}%，恢复原始大小`}>
            <span>{zoom.percent}%</span>
          </Button>
          <Button disabled={!canZoom} {...focusableButton(!canZoom || zoom.percent >= 200, zoom.zoomIn)}>放大</Button>
        </Space.Compact>
        <Button disabled={!canZoom} onClick={zoom.fitWidth} aria-pressed={zoom.fitting}>适应宽度</Button>
        <Button disabled={!activeField && !canJumpToField} onClick={() => {
          if (activeField) focusSignField(activeField);
          else if (canJumpToField && selectedTargetPageNo) {
            pendingLocation.current = { index, page: selectedTargetPageNo };
            setPageNo(selectedTargetPageNo);
          }
        }}>定位签署区</Button>
        {showLifecycleActions && <><Button onClick={onSave} disabled={readonly}>保存</Button>
        <Button onClick={onValidate} disabled={readonly}>后端校验</Button>
        <Button onClick={onPublish} disabled={readonly}>发布</Button></>}
      </div>

      <aside className="contract-template-pdf-workbench__pane">
        <Typography.Title className="contract-template-pdf-workbench__title" level={2}>页面</Typography.Title>
        {(previewJob?.pages ?? []).map((item) => {
          const count = countFieldsOnPage(fields, item.pageNo, previewJob);
          return (
            <Button
              key={item.pageNo}
              className="contract-template-pdf-workbench__thumbnail"
              aria-pressed={item.pageNo === page?.pageNo}
              type={item.pageNo === page?.pageNo ? 'primary' : 'default'}
              onClick={() => setPageNo(item.pageNo)}
            >
              {`第 ${item.pageNo} 页 · ${count} 个签署区`}
            </Button>
          );
        })}
        <Button block disabled={readonly || signers.length === 0} onClick={addCoordinateField}>新增坐标签署区</Button>
        {document && !readonly && fields.length > 0 && <Typography.Paragraph type="secondary"
          className="contract-template-pdf-workbench__keys">
          选中签署区后可用方向键移动。按住 Shift 再按方向键可调整坐标签署区尺寸。
        </Typography.Paragraph>}
      </aside>

      <section className="contract-template-pdf-workbench__pane contract-template-pdf-workbench__canvas"
        aria-label="签署版面预览" tabIndex={document && page ? 0 : undefined}>
        <div ref={zoom.widthRef}>
        {document && page ? (
          <ContractPdfPageCanvas
            document={document}
            pageNo={page.pageNo}
            pageSize={{ width: Number(page.width), height: Number(page.height) }}
            fields={fields}
            selectedFieldIndex={index}
            keywordMatches={previewJob?.keywordMatches ?? []}
            resolvedFields={previewJob?.resolvedFields ?? []}
            signerColors={signerColors}
            activeRef={setActiveField}
            scale={zoom.percent / 100}
            readonly={readonly}
            onFieldsChange={onFieldsChange}
            onSelect={setSelection}
          />
        ) : loading ? (
          <Spin />
        ) : previewState === 'failed' ? (
          <Alert type="error" showIcon message={(previewJob && previewJobErrorMessage(previewJob))
            || '暂时无法显示文档，请刷新预览重试。'} />
        ) : (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={previewState === 'forbidden'
            ? '请联系管理员申请预览权限。'
            : '刷新预览后，可在文档上查看签署区。'} />
        )}
        </div>
      </section>

      <aside className="contract-template-pdf-workbench__pane">
        <Typography.Title className="contract-template-pdf-workbench__title" level={2}>属性</Typography.Title>
        <Space direction="vertical" style={{ width: '100%' }}>
          {selected ? (
            <>
              {fields.length > 1 && <label className="contract-template-pdf-workbench__form-field">
                <Typography.Text>选择签署区</Typography.Text>
                <Select aria-label="选择签署区" value={index} onChange={setSelection}
                  options={fields.map((field, position) => ({
                    value: position, label: `${position + 1} · ${field.fieldKey || '未命名'}`
                  }))} />
              </label>}
              <label className="contract-template-pdf-workbench__form-field">
                <Typography.Text>字段标识</Typography.Text>
                <Input ref={keyInput} aria-label="字段标识" disabled={readonly} value={selected.fieldKey}
                  aria-invalid={Boolean(keyError)} aria-describedby={keyError ? keyErrorId : undefined}
                  status={keyError ? 'error' : undefined}
                  onChange={(event) => updateSelected({ fieldKey: event.target.value })} />
              </label>
              {keyError && <Typography.Text type="danger" id={keyErrorId} role="alert">{keyError}</Typography.Text>}
              <Card size="small" title="签署设置" className="contract-template-pdf-workbench__property-card">
                <div className="contract-template-pdf-workbench__form-grid">
                  <label className="contract-template-pdf-workbench__form-field">
                    <Typography.Text>签署角色</Typography.Text>
                    <Select showSearch optionFilterProp="label"
                      aria-label="签署角色"
                      disabled={readonly}
                      value={selected.signerKey}
                      options={signers.map((signer) => ({ value: signer.signerKey, label: signer.signerRole || signer.signerKey }))}
                      onChange={(signerKey) => updateSelected({ signerKey })}
                    />
                  </label>
                  <label className="contract-template-pdf-workbench__form-field">
                    <Typography.Text>定位方式</Typography.Text>
                    <Select showSearch optionFilterProp="label"
                      aria-label="定位方式"
                      disabled={readonly}
                      value={selected.positionType}
                      options={[
                        { value: 'COORDINATE', label: '坐标' },
                        { value: 'KEYWORD', label: '关键字' }
                      ]}
                      onChange={(positionType) => updateSelected(synchronizeSignFieldPosition(selected, positionType, pageNo))}
                    />
                  </label>
                  <PurposeSelect
                    disabled={readonly}
                    value={selected.sealPurpose}
                    onChange={(sealPurpose) => updateSelected({ sealPurpose })}
                  />
                </div>
              </Card>
              <Card size="small" title="签署区尺寸" className="contract-template-pdf-workbench__property-card">
                <div className="contract-template-pdf-workbench__number-grid">
                  <DecimalInput label="宽度" disabled={readonly} value={selected.width} onChange={(width) => updateSelected({ width })} />
                  <DecimalInput label="高度" disabled={readonly} value={selected.height} onChange={(height) => updateSelected({ height })} />
                </div>
              </Card>
              {selected.positionType === 'KEYWORD' ? (
                <Card size="small" title="关键词定位" className="contract-template-pdf-workbench__property-card">
                  <Typography.Paragraph type="secondary" className="contract-template-pdf-workbench__hint">
                    填写 PDF 中实际出现的文字，系统会按“匹配第几处”确定签署位置。
                  </Typography.Paragraph>
                  <label className="contract-template-pdf-workbench__form-field contract-template-pdf-workbench__form-field--full">
                    <Typography.Text>定位关键字</Typography.Text>
                    <Input aria-label="定位关键字" disabled={readonly} value={selected.keyword ?? ''} onChange={(event) => updateSelected({ keyword: event.target.value })} />
                  </label>
                  <div className="contract-template-pdf-workbench__number-grid">
                    <label className="contract-template-pdf-workbench__number-field">
                      <Typography.Text>匹配第几处</Typography.Text>
                      <InputNumber
                        aria-label="匹配第几处"
                        disabled={readonly}
                        value={selected.keywordOccurrence ?? 1}
                        min={1}
                        onChange={(value) => updateSelected({ keywordOccurrence: Number(value ?? 1) })}
                      />
                    </label>
                    <div className="contract-template-pdf-workbench__match-status">
                      <Typography.Text>{keywordSummary(selected, previewJob)}</Typography.Text>
                    </div>
                  </div>
                  {resolved ? (
                    <div className="contract-template-pdf-workbench__resolved-status">
                      <Typography.Text>{resolvedText(resolved)}</Typography.Text>
                      <Button size="small" onClick={() => setPageNo(resolved.pageNo)}>跳到匹配页</Button>
                    </div>
                  ) : null}
                  <div className="contract-template-pdf-workbench__offset-section">
                    <Typography.Text strong>相对关键词微调</Typography.Text>
                    <Typography.Paragraph type="secondary" className="contract-template-pdf-workbench__hint">
                      X 向右为正，Y 向上为正；也可以直接拖动画布上的最终签署框。
                    </Typography.Paragraph>
                    <div className="contract-template-pdf-workbench__number-grid">
                      <DecimalInput label="X 偏移（向右）" disabled={readonly} value={selected.keywordOffsetX ?? '0'} onChange={(keywordOffsetX) => updateSelected({ keywordOffsetX })} />
                      <DecimalInput label="Y 偏移（向上）" disabled={readonly} value={selected.keywordOffsetY ?? '0'} onChange={(keywordOffsetY) => updateSelected({ keywordOffsetY })} />
                    </div>
                  </div>
                </Card>
              ) : (
                <div className="contract-template-pdf-workbench__number-grid">
                  <DecimalInput label="X 坐标" disabled={readonly} value={selected.x ?? '0'} onChange={(x) => updateSelected({ x })} />
                  <DecimalInput label="Y 坐标" disabled={readonly} value={selected.y ?? '0'} onChange={(y) => updateSelected({ y })} />
                  <PageSelect
                    disabled={readonly}
                    pageNo={selected.pageNo ?? pageNo}
                    pages={previewJob?.pages ?? []}
                    onChange={updateCoordinatePage}
                  />
                </div>
              )}
              <Button danger disabled={readonly} onClick={() => {
                onFieldsChange(deleteSignField(fields, index));
                setSelection(Math.max(0, index - 1));
              }}>删除当前签署区</Button>
            </>
          ) : <Typography.Text type="secondary">请选择签署区</Typography.Text>}
          <Card size="small" title="样例数据">
            <pre>{JSON.stringify(sampleData ?? {}, null, 2)}</pre>
          </Card>
          {onEditFieldsJson
            ? <Button onClick={onEditFieldsJson} disabled={readonly}>高级 JSON</Button>
            : <>
              <Button onClick={() => setAdvancedJson(value => !value)}
                aria-expanded={advancedJson}>查看签署区域 JSON</Button>
              {advancedJson && <Input.TextArea aria-label="签署区域 JSON" readOnly rows={8}
                value={JSON.stringify(fields, null, 2)} />}
            </>}
        </Space>
      </aside>
    </div>
  );
}

function DecimalInput({
  label,
  value,
  disabled,
  onChange
}: {
  label: string;
  value: string;
  disabled?: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <label className="contract-template-pdf-workbench__number-field">
      <Typography.Text>{label}</Typography.Text>
      <Input
        aria-label={label}
        disabled={disabled}
        value={value}
        onChange={(event) => onChange(event.target.value)}
      />
    </label>
  );
}

function PageSelect({
  pageNo,
  pages,
  disabled,
  onChange
}: {
  pageNo: number;
  pages: Array<{ pageNo: number }>;
  disabled?: boolean;
  onChange: (value: number) => void;
}) {
  const options = pages.length
    ? pages.map((page) => ({ value: page.pageNo, label: `第 ${page.pageNo} 页` }))
    : [{ value: pageNo, label: `第 ${pageNo} 页` }];
  return (
    <label className="contract-template-pdf-workbench__number-field contract-template-pdf-workbench__number-field--full">
      <Typography.Text>签署页</Typography.Text>
      <Select showSearch optionFilterProp="label"
        aria-label="签署页"
        disabled={disabled}
        value={pageNo}
        options={options}
        onChange={onChange}
      />
    </label>
  );
}

function PurposeSelect({
  value,
  disabled,
  onChange
}: {
  value?: string;
  disabled?: boolean;
  onChange: (value?: string) => void;
}) {
  return (
    <label className="contract-template-pdf-workbench__form-field contract-template-pdf-workbench__form-field--full">
      <Typography.Text>签署用途</Typography.Text>
      <Select showSearch optionFilterProp="label"
        aria-label="签署用途"
        disabled={disabled}
        allowClear
        value={value}
        options={purposeOptions}
        onChange={onChange}
      />
    </label>
  );
}

const purposeOptions = [
  { value: 'CONTRACT_SEAL', label: '合同签署章' },
  { value: 'COMPANY_SEAL', label: '公司印章' },
  { value: 'COUNTERPARTY_SIGNATURE', label: '客户签字/盖章' },
  { value: 'APPROVAL', label: '审批用章' }
];

function resolveStatus(
  previewState: ContractTemplatePdfWorkbenchProps['previewState'],
  previewJob?: ContractTemplatePreviewJob
) {
  if (previewState === 'forbidden') return '无预览权限';
  if (previewState === 'loading') {
    return '正在生成预览…';
  }
  if (previewState === 'expired' || previewJob?.status === 'EXPIRED') {
    return '预览已过期';
  }
  if (previewState === 'stale') {
    return '内容已改，请刷新';
  }
  if (previewState === 'failed' || previewJob?.status === 'FAILED') {
    return 'PDF 预览失败';
  }
  if (previewJob?.status === 'SUCCEEDED') {
    return 'PDF 预览已生成';
  }
  return '尚未生成预览';
}

function keywordSummary(field: ContractSignFieldDefinition, previewJob?: ContractTemplatePreviewJob) {
  const matches = (previewJob?.keywordMatches ?? []).filter((match) => match.fieldKey === field.fieldKey);
  if (matches.length === 0) {
    return '未找到关键字匹配，请确认 PDF 预览已刷新且关键字文本存在';
  }
  if (matches.length === 1) {
    return '已匹配 1 处';
  }
  return `已匹配 ${matches.length} 处，当前使用第 ${field.keywordOccurrence ?? 1} 处`;
}

function countFieldsOnPage(
  fields: ContractSignFieldDefinition[],
  pageNo: number,
  previewJob?: ContractTemplatePreviewJob
) {
  return fields.filter((field) => {
    if (field.positionType === 'COORDINATE') {
      return fieldsForPage([field], pageNo).length > 0;
    }
    return keywordResolvedRect(
      field,
      previewJob?.keywordMatches ?? [],
      previewJob?.resolvedFields ?? []
    )?.pageNo === pageNo;
  }).length;
}

function focusSignField(field: HTMLElement) {
  field.focus({ preventScroll: true });
  field.scrollIntoView({ block: 'center', inline: 'center' });
}

function selectedFieldPageNo(
  selected: ContractSignFieldDefinition | undefined,
  resolved: ContractTemplatePreviewResolvedField | undefined
) {
  if (!selected) {
    return undefined;
  }
  if (selected.positionType === 'COORDINATE') {
    return selected.pageNo;
  }
  return resolved?.pageNo;
}

function resolvedText(resolved: ContractTemplatePreviewResolvedField) {
  return `最终签署区：第 ${resolved.pageNo} 页，x=${resolved.x}，y=${resolved.y}，${resolved.width} × ${resolved.height}`;
}
