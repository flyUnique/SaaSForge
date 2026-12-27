import { DeleteOutlined } from '@ant-design/icons';
import { Button, Form, Radio, Typography } from 'antd';
import { useId, useState } from 'react';

import type { InvalidateReportPlanCachePayload, ReportOperationsCacheStats } from '../../../entities/reporting/operationsTypes';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import {
  ReportSelect, VersionSelect, useReportCatalog, useVersionCatalog,
  type ReportLoader, type VersionLoader
} from '../management/ReportCatalog';
import { versionLabel } from '../management/reportPresentation';

type Props = {
  disabled: boolean;
  loadReportOptions?: ReportLoader;
  loadVersionOptions?: VersionLoader;
  invalidateCache: (payload?: InvalidateReportPlanCachePayload) => Promise<ReportOperationsCacheStats>;
  onSuccess: (cache: ReportOperationsCacheStats) => void;
};

export function ReportCacheControls({ disabled, loadReportOptions, loadVersionOptions, invalidateCache, onSuccess }: Props) {
  const reportControlId = useId();
  const [wholeApp, setWholeApp] = useState(false);
  const [reportId, setReportId] = useState<string>();
  const [versionId, setVersionId] = useState<string>();
  const reports = useReportCatalog(loadReportOptions);
  const versions = useVersionCatalog(loadVersionOptions, reportId);
  const version = versions.items.find(item => item.id === versionId && item.reportDefinitionId === reportId);
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const lock = useSubmissionLock();
  const requests = useRequestEpoch();

  function selectReport(id?: string) {
    setReportId(id);
    setVersionId(undefined);
  }

  function invalidate() {
    if (disabled || lock.isLocked() || (!wholeApp && !version)) return;
    const report = reports.findReport(reportId);
    const target = !wholeApp && version
      ? `“${report?.name ?? reportId}”的${versionLabel(version.revisionNo, version.status)}`
      : '当前应用下所有报表版本';
    const payload = wholeApp ? {} : { reportVersionId: version!.id };
    return confirm({
      title: wholeApp ? '清除当前应用的全部报表缓存？' : '清除指定版本的报表缓存？',
      content: `将清除${target}的执行计划缓存。下次运行时会重新编译，已有快照会保留。`,
      okText: '确认清除', danger: true,
      returnFocusTo: () => document.getElementById(reportControlId),
      onConfirm: () => lock.run(async () => {
        const current = requests.begin('invalidate');
        const cache = await invalidateCache(payload);
        if (!current()) return;
        onSuccess(cache);
        setWholeApp(false);
        void message.success('缓存已失效');
      }),
      getErrorMessage: () => '缓存清除失败，请核对权限和版本后重试。'
    });
  }

  return <Form className="report-cache-controls" component="div" layout="vertical">
    <Radio.Group aria-label="缓存清除范围" value={wholeApp} disabled={lock.pending}
      onChange={event => { setWholeApp(event.target.value); selectReport(); }}
      options={[{ label: '指定版本', value: false }, { label: '当前应用全部版本', value: true }]} />
    {wholeApp ? <Typography.Text type="danger">此操作会影响当前应用下所有报表的执行计划缓存。</Typography.Text> : <>
      <div className="report-cache-selectors">
        <Form.Item label="报表" htmlFor={reportControlId}>
          <ReportSelect catalog={reports} id={reportControlId} placeholder="选择报表" value={reportId}
            disabled={lock.pending} allowClear onChange={selectReport} />
        </Form.Item>
        <Form.Item label="版本" htmlFor="report-operations-cache-version">
          <VersionSelect catalog={versions} id="report-operations-cache-version" placeholder={reportId ? '选择版本' : '请先选择报表'}
            allowClear disabled={!reportId || lock.pending} value={versionId} onChange={setVersionId} />
        </Form.Item>
      </div>
      {reports.error}
      {versions.error}
    </>}
    <Button danger icon={<DeleteOutlined aria-hidden />} disabled={disabled || (!wholeApp && !version)}
      loading={lock.pending} onClick={() => void invalidate()}>清除缓存</Button>
  </Form>;
}
