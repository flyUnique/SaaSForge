import { PlayCircleOutlined } from '@ant-design/icons';
import { Alert, Button, Result } from 'antd';
import { useEffect, useRef, useState } from 'react';

import { reportingApi } from '../../../shared/api/reportingApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';

type Props = {
  reportId: string;
  name: string;
  onBack?: () => void;
  onOpenViewer?: (code: string) => void;
};

export function ReportPublishedResult({ reportId, name, onBack, onOpenViewer }: Props) {
  const heading = useRef<HTMLSpanElement>(null);
  useEffect(() => { heading.current?.focus(); }, [reportId]);
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const [error, setError] = useState(false);

  function open() {
    return lock.run(async () => {
      const current = requests.begin('report');
      setError(false);
      try {
        const report = await reportingApi.getReport(reportId);
        if (!current()) return;
        if (report.id !== reportId || !report.code) throw new Error();
        onOpenViewer?.(report.code);
      } catch {
        if (current()) setError(true);
      }
    });
  }

  return <section className="report-published">
    <Result status="success" title={<span ref={heading} role="heading" aria-level={1} tabIndex={-1}>“{name}”发布成功</span>} subTitle="报表已发布，当前草稿已结束。"
      extra={[
        onOpenViewer && <Button key="run" type="primary" icon={<PlayCircleOutlined aria-hidden />}
          loading={lock.pending} onClick={() => void open()}>前往运行</Button>,
        onBack && <Button key="list" onClick={onBack}>返回报表列表</Button>
      ]} />
    {error && <Alert showIcon type="warning" message="报表已发布，暂时无法打开运行页。请重试或从报表列表进入。" />}
  </section>;
}
