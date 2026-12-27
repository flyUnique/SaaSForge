import { BarChartOutlined, CameraOutlined, ClockCircleOutlined, HistoryOutlined, PlusOutlined, TableOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { useEffect, useRef, useState } from 'react';

import { usePermission } from '../../features/permissions/usePermission';
import { ReportExecutionList } from '../../features/reporting/management/ReportExecutionList';
import { ReportSchedules } from '../../features/reporting/management/ReportSchedules';
import { ReportSnapshotList } from '../../features/reporting/management/ReportSnapshotList';
import { useReportNavigation } from '../../features/reporting/management/useReportNavigation';
import { ReportOperationsPanel } from '../../features/reporting/operations/ReportOperationsPanel';
import { ReportResources } from '../../features/reporting/resource-center/ReportResources';
import { reportingApi } from '../../shared/api/reportingApi';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';

export function ReportsPage() {
  const navigation = useReportNavigation();
  const center = useRef<HTMLElement>(null);
  const [creating, setCreating] = useState(false);
  const canWrite = usePermission(['report:definition:write']);
  const canReadExecutions = usePermission(['report:execution:read']);
  const canViewSnapshots = usePermission(['report:snapshot:view']);
  const canOperate = usePermission(['report:operation:read']);
  const canInvalidate = usePermission(['report:operation:write']);

  const tabs = [
    {
      key: 'resources', label: '报表资源', short: '资源', icon: <TableOutlined aria-hidden />,
      children: <ReportResources navigation={navigation} canReadExecutions={canReadExecutions}
        canViewSnapshots={canViewSnapshots} canWrite={canWrite} creating={creating} closeCreate={() => setCreating(false)} />
    },
    {
      key: 'executions', label: '执行记录', short: '执行', icon: <HistoryOutlined aria-hidden />, allowed: canReadExecutions,
      children: <ReportExecutionList {...navigation.executions} loadExecutions={reportingApi.listExecutions}
        loadReportOptions={reportingApi.listReports} loadRequesterOptions={reportingApi.listExecutionRequesterOptions}
        onViewResult={canViewSnapshots ? navigation.openSnapshot : undefined} />
    },
    {
      key: 'snapshots', label: '快照记录', short: '快照', icon: <CameraOutlined aria-hidden />, allowed: canViewSnapshots,
      children: <ReportSnapshotList {...navigation.snapshots} loadSnapshots={reportingApi.listSnapshots}
        loadReportOptions={reportingApi.listReports} loadVersionOptions={reportingApi.listVersions}
        onViewResult={snapshot => navigation.openSnapshot(snapshot.id)} />
    },
    {
      key: 'operations', label: '运行运维', short: '运维', icon: <BarChartOutlined aria-hidden />, allowed: canOperate,
      children: <ReportOperationsPanel loadOverview={reportingApi.getReportOperationsOverview}
        loadQuotas={reportingApi.getReportOperationsQuotas} loadTrends={reportingApi.getReportOperationsTrends}
        invalidateCache={reportingApi.invalidateReportPlanCache} loadReportOptions={reportingApi.listReports}
        loadVersionOptions={reportingApi.listVersions} canInvalidate={canInvalidate}
        onFailures={canReadExecutions ? id => navigation.records('executions', id, 'FAILED') : undefined} />
    },
    {
      key: 'schedules', label: '定时计划', short: '计划', icon: <ClockCircleOutlined aria-hidden />, allowed: canReadExecutions,
      children: <ReportSchedules navigation={navigation} canViewSnapshots={canViewSnapshots} />
    }
  ].filter(tab => tab.allowed !== false);
  const active = tabs.find(tab => tab.key === navigation.requestedTab)?.key ?? 'resources';

  const previousTab = useRef(active);
  useEffect(() => {
    if (previousTab.current === active) return;
    previousTab.current = active;
    // A drill-down removes its own button together with the old tab panel.
    const root = center.current;
    if (root && root.ownerDocument.activeElement === root.ownerDocument.body) {
      root.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus();
    }
  }, [active]);

  return <section ref={center} className="report-center">
    <ConsolePageHeader title="报表" primaryAction={active === 'resources' && canWrite &&
      <Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={() => setCreating(true)}>新建报表</Button>} />
    <ConsoleTabs tabListLabel="报表管理" activeKey={active} onChange={navigation.changeTab} destroyOnHidden
      items={tabs.map(({ key, label, short, icon, children }) => ({
        key, icon, children: active === key ? children : null,
        label: <span><span className="report-tab-full">{label}</span><span className="report-tab-short" aria-hidden>{short}</span></span>
      }))} />
  </section>;
}
