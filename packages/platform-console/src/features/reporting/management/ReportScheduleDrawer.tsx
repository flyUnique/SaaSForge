import { Alert, AutoComplete, Button, Form, Input, Select, Space, Switch } from 'antd';
import { useRef, useState } from 'react';

import type { ReportId } from '../../../entities/reporting/definitionTypes';
import type { CreateReportSchedulePayload, ReportScheduleView, UpdateReportSchedulePayload } from '../../../entities/reporting/scheduleTypes';
import { scheduleCronRule } from '../../../shared/utils/scheduleCron';
import { scheduleTimeZoneRules } from '../../../shared/utils/scheduleTimeZone';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { ReportSelect, VersionSelect, useReportCatalog, useVersionCatalog, type ReportLoader, type VersionLoader } from './ReportCatalog';
import { ReportScheduleTiming } from './ReportScheduleTiming';
import { useScheduleParameters, type ScheduleParameterLoader } from './useScheduleParameters';
import './reportManagement.css';

type ReportScheduleFormValues = Pick<CreateReportSchedulePayload, 'scheduleName' | 'cronExpression' | 'timezone' | 'reportVersionId' | 'enabled'>
  & { reportDefinitionId?: ReportId; selectionMode: 'FIXED' | 'FOLLOW' };

type ReportScheduleDrawerProps = {
  open: boolean;
  reportDefinitionId?: ReportId;
  schedule?: ReportScheduleView;
  loadReportOptions?: ReportLoader;
  loadVersionOptions?: VersionLoader;
  loadParameters?: ScheduleParameterLoader;
  onClose: () => void;
  onSubmit: (reportDefinitionId: ReportId, payload: CreateReportSchedulePayload | UpdateReportSchedulePayload) => Promise<void>;
};

const commonZones = ['Asia/Shanghai', 'Asia/Hong_Kong', 'Asia/Tokyo', 'Asia/Singapore', 'UTC', 'Europe/London', 'America/New_York'];
const timezones = new Set(commonZones);
const { supportedValuesOf } = Intl as typeof Intl & { supportedValuesOf?: (type: 'timeZone') => string[] };
for (const zone of supportedValuesOf?.('timeZone') ?? []) timezones.add(zone);
const zoneOptions = Array.from(timezones, value => ({ value }));

export function ReportScheduleDrawer({ open, ...props }: ReportScheduleDrawerProps) {
  return open ? <ScheduleEditor key={props.schedule?.id ?? props.reportDefinitionId ?? 'new'} {...props} /> : null;
}

function ScheduleEditor({ reportDefinitionId, schedule, loadReportOptions, loadVersionOptions, loadParameters, onClose, onSubmit }: Omit<ReportScheduleDrawerProps, 'open'>) {
  const [form] = Form.useForm<ReportScheduleFormValues>();
  const [notificationPolicy, setNotificationPolicy] = useState(schedule?.notificationPolicy ?? {});
  const [sharePolicy, setSharePolicy] = useState(schedule?.sharePolicy ?? {});
  const notificationRef = useRef<JsonObjectEditorHandle>(null);
  const shareRef = useRef<JsonObjectEditorHandle>(null);
  const editor = useEditorInteraction({ open: true, onClose });
  const { hasRouter } = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const initialValues: ReportScheduleFormValues = {
    reportDefinitionId: schedule?.reportDefinitionId ?? reportDefinitionId,
    scheduleName: schedule?.scheduleName ?? '',
    cronExpression: schedule?.cronExpression ?? '0 0 9 * * *',
    timezone: schedule?.timezone ?? 'Asia/Shanghai',
    reportVersionId: schedule?.reportVersionId ?? undefined,
    selectionMode: schedule?.selectionMode ?? 'FIXED',
    enabled: schedule?.status !== 'DISABLED'
  };
  const reportId = Form.useWatch('reportDefinitionId', form);
  const versionId = Form.useWatch('reportVersionId', form);
  const mode = Form.useWatch('selectionMode', form) ?? initialValues.selectionMode;
  const reports = useReportCatalog(loadReportOptions);
  const versions = useVersionCatalog(loadVersionOptions, mode === 'FIXED' ? reportId : undefined);
  const existing = schedule?.selectionMode === 'FIXED' && !!schedule.routeBindingId;

  const parameters = useScheduleParameters({
    reportId, versionId: mode === 'FIXED' ? versionId ?? (existing ? schedule.reportVersionId ?? undefined : undefined) : undefined,
    initial: schedule?.parameters, load: loadParameters, disabled: editor.pending, onEdit: editor.markDirty
  });

  function submit() {
    return editor.submit(async current => {
      const values = await form.validateFields();
      const nextParameters = parameters.validate();
      if (!nextParameters) return;
      const nextNotificationPolicy = notificationRef.current?.validate() ?? notificationPolicy;
      const nextSharePolicy = shareRef.current?.validate() ?? sharePolicy;
      if (!current()) return;
      await onSubmit(values.reportDefinitionId!, {
        reportVersionId: values.selectionMode === 'FIXED' ? values.reportVersionId || null : null,
        selectionMode: values.selectionMode,
        scheduleName: values.scheduleName.trim(),
        cronExpression: values.cronExpression.trim(),
        timezone: values.timezone.trim(),
        parameters: nextParameters,
        notificationPolicy: nextNotificationPolicy,
        sharePolicy: nextSharePolicy,
        enabled: values.enabled
      });
      if (current()) onClose();
    }, form);
  }

  return <DetailDrawer open onClose={() => void editor.close()} width={736} title={schedule ? '编辑调度计划' : '新建调度计划'}
    closable={!editor.pending} keyboard={!editor.pending} maskClosable={!editor.pending}
    footer={<Space>
      <Button onClick={() => void editor.close()} disabled={editor.pending}>取消</Button>
      <Button type="primary" disabled={parameters.loading} loading={editor.pending} onClick={() => void submit()}>保存</Button>
    </Space>}>
    {hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    {editor.error && <Alert type="error" showIcon message={editor.error} />}
    {reports.error}
    {versions.error}
    <Form className="report-schedule-fields" disabled={editor.pending} scrollToFirstError={{ focus: true }}
      onValuesChange={changes => {
        editor.markDirty();
        if ('reportDefinitionId' in changes) form.setFieldValue('reportVersionId', undefined);
      }} form={form} layout="vertical" initialValues={initialValues}>
      <Form.Item name="reportDefinitionId" label="报表" rules={[{ required: true, message: '请选择报表' }]}>
        <ReportSelect catalog={reports} fallback={schedule?.reportCode} aria-label="报表"
          disabled={Boolean(schedule) || editor.pending} placeholder="搜索报表名称或编码" style={{ width: '100%' }} />
      </Form.Item>
      <Form.Item name="scheduleName" label="计划名称" rules={[{ required: true, whitespace: true, message: '请输入计划名称' }]}>
        <Input placeholder="例如，每日汇总" />
      </Form.Item>
      <Form.Item className="report-schedule-section" name="cronExpression" label="执行频率"
        rules={[{ required: true, whitespace: true, message: '请设置执行时间' }, scheduleCronRule]}>
        <ReportScheduleTiming disabled={editor.pending} />
      </Form.Item>
      <Form.Item name="timezone" label="执行时区" rules={scheduleTimeZoneRules}>
        <AutoComplete options={zoneOptions}
          onInputKeyDown={event => {
            // Escape should dismiss the suggestions without clearing the search input's saved zone.
            if (event.key === 'Escape') event.preventDefault();
          }}
          filterOption={(input, option) => option?.value.toLowerCase().includes(input.toLowerCase()) ?? false} />
      </Form.Item>
      <Form.Item name="enabled" label="启用计划" valuePropName="checked">
        <Switch checkedChildren="启用" unCheckedChildren="停用" />
      </Form.Item>
      <Form.Item name="selectionMode" label="版本选择模式" rules={[{ required: true }]}>
        <Select options={[{ value: 'FIXED', label: '固定版本' }, { value: 'FOLLOW', label: '跟随当前路由策略' }]} />
      </Form.Item>
      {mode === 'FIXED' ? (
        <Form.Item name="reportVersionId" label="固定版本"
          extra={existing ? '留空会保留原先锁定的版本。' : '留空时在保存计划时锁定当前可用版本。'}>
          <VersionSelect catalog={versions} allowClear publishedOnly disabled={!reportId || editor.pending}
            placeholder={!reportId ? '请先选择报表' : existing ? '保留原版本' : '锁定当前版本'} style={{ width: '100%' }} />
        </Form.Item>
      ) : <Form.Item><Alert type="info" showIcon message="每次执行时选择可用版本，同一次执行的重试沿用原版本。" /></Form.Item>}
    </Form>
    <div className="report-schedule-policies">
      <section><strong>运行参数</strong>{parameters.fields}</section>
      <section><strong>通知策略</strong>
        <JsonObjectEditor disabled={editor.pending} ref={notificationRef} value={notificationPolicy} onChange={setNotificationPolicy} onEdit={editor.markDirty}
          addButtonLabel="新增通知策略" emptyText="暂无通知策略" ariaLabelPrefix="通知策略" />
      </section>
      <section><strong>分享策略</strong>
        <JsonObjectEditor disabled={editor.pending} ref={shareRef} value={sharePolicy} onChange={setSharePolicy} onEdit={editor.markDirty}
          addButtonLabel="新增分享策略" emptyText="暂无分享策略" ariaLabelPrefix="分享策略" />
      </section>
    </div>
  </DetailDrawer>;
}
