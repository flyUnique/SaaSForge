import { TableOutlined } from '@ant-design/icons';
import { Alert, Button, Typography } from 'antd';

import type { ReportValidationResult } from '../../../entities/reporting/definitionTypes';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { valueTypeLabels } from '../parameters/parameterLabels';
import type { ReportDraftState } from './useReportDraft';
import {
  resourceTargetFromValidationIssue,
  resourceTypeLabels,
  structuredResourceTarget,
  type ReportResourceDiagnostic,
  type ReportResourceTarget
} from './resources/reportResourceModel';

type ReviewProps = {
  draft: ReportDraftState;
  validation?: ReportValidationResult | null;
  diagnostics: readonly ReportResourceDiagnostic[];
  checking: boolean;
  editable: boolean;
  onReturn: () => void;
  onSelectSheet: (key: string) => void;
  onEdit: (target: ReportResourceTarget) => void;
};

export function ReportPublishReview({ draft, validation, diagnostics, checking, editable, onReturn, onSelectSheet, onEdit }: ReviewProps) {
  const { workbook, parameters, datasets, resultSlots, presentation, zoneId } = draft.definition;
  const issues = [
    ...diagnostics.map(issue => ({ ...issue, target: structuredResourceTarget(issue.location.split('/')) })),
    ...(validation?.issues ?? []).map(issue => ({ ...issue, severity: 'ERROR', target: resourceTargetFromValidationIssue(issue) }))
  ];
  const errors = issues.filter(issue => issue.severity === 'ERROR').length;
  const warnings = issues.length - errors;
  const result = draft.dirty ? '请先保存草稿'
    : checking ? '正在核对报表资源'
      : errors || validation?.successful === false ? '校验未通过，请处理下方问题'
        : validation?.successful ? (draft.status === 'DRAFT' ? '当前草稿校验通过' : '当前版本校验通过')
          : draft.status === 'DRAFT' ? '请先校验当前草稿' : '当前版本没有校验记录';

  function action(target?: ReportResourceTarget) {
    if (!editable || !target) return;
    const exists = target.type === 'PARAMETER' ? parameters.some(item => item.parameterKey === target.key)
      : target.type === 'DATASET' ? !checking && datasets.some(item => item.datasetKey === target.key)
        : resultSlots.some(item => item.slotKey === target.key);
    if (!exists) return;
    const label = resourceTypeLabels[target.type];
    return <Button size="small" aria-label={`修改${label} ${target.key}`} onClick={() => onEdit(target)}>修改{label}</Button>;
  }

  return <section className="report-designer-review" aria-label="发布条件检查">
    <div className="report-check-header">
      <Typography.Title level={2} tabIndex={-1} data-report-stage-title>发布条件检查</Typography.Title>
      <Button size="small" onClick={onReturn}>返回画布处理</Button>
    </div>
    <div className="report-check-summary">
      <span>版本 {draft.revisionNo}</span>
      <span>{workbook.sheets.length} 张工作表</span>
      <span>{parameters.length} 个参数</span>
      <span>{datasets.length} 个数据集</span>
      <span>{resultSlots.length} 个结果槽位</span>
    </div>
    <Alert type={draft.dirty ? 'warning' : checking ? 'info' : errors || validation?.successful === false ? 'error' : validation?.successful ? 'success' : 'info'}
      message={result} showIcon />
    {issues.length > 0 && <Typography.Text strong>{errors} 项错误 · {warnings} 项提醒</Typography.Text>}
    {issues.map((issue, index) =>
      <Alert key={`${issue.code}-${issue.location}-${index}`} type={issue.severity === 'ERROR' ? 'error' : 'warning'}
        showIcon message={issue.message} description={issue.location} action={action(issue.target)} />
    )}
    <div className="report-check-details">
      <section>
        <Typography.Text strong>工作表</Typography.Text>
        <ul>{workbook.sheets.map(sheet => <li key={sheet.sheetKey}>
          <div>
            <div><TableOutlined aria-hidden /> {sheet.title}</div>
            <small>{sheet.cells.length} 个单元格 · {sheet.cells.filter(cell => cell.kind === 'FORMULA').length} 个公式 · {sheet.repeatRegions.length} 个重复区域</small>
          </div>
          <Button size="small" type="link" aria-label={`查看工作表 ${sheet.title}`} onClick={() => onSelectSheet(sheet.sheetKey)}>查看工作表</Button>
        </li>)}</ul>
      </section>
      <section>
        <Typography.Text strong>运行设置</Typography.Text>
        <dl>
          <dt>结果视图</dt><dd>{presentation.viewType === 'WORKBOOK' ? '工作簿' : `自定义页面 · ${presentation.rendererKey}`}</dd>
          <dt>执行时区</dt><dd>{zoneId}</dd>
          {validation && !draft.dirty && <><dt>校验时间</dt><dd>{formatDateTime(validation.validatedAt)}</dd></>}
          {parameters.length > 0 && <><dt>运行参数</dt><dd>{parameters.map(item => <div key={item.parameterKey}>
            {item.parameterKey} · {valueTypeLabels[item.valueType]} · {item.required ? '必填' : '选填'}
          </div>)}</dd></>}
        </dl>
      </section>
    </div>
  </section>;
}
