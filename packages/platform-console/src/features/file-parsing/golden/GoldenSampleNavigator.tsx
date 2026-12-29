import { SearchOutlined } from '@ant-design/icons';
import { Button, Empty, Input, Select, Space, Typography } from 'antd';
import { Fragment, useCallback, useState } from 'react';
import type { FileParseDebugRevision } from '../../../entities/file-parsing/debugTypes';
import { listFileParseDebugCases, listFileParseDebugRevisions } from '../../../shared/api/fileParsingApi';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { directoryFilter } from '../../../shared/utils/directorySearch';
import { QueryFeedback } from './GoldenFeedback';
import { useGoldenTheme } from './useGoldenTheme';
import { useGoldenQuery } from './useGoldenQuery';

type Props = {
  selected?: FileParseDebugRevision;
  onSelecting: () => void;
  onSelect: (revision: FileParseDebugRevision) => void;
  onForbidden: () => void;
};

const pageSize = 20;

export function GoldenSampleNavigator({ selected, onSelecting, onSelect, onForbidden }: Props) {
  const goldenTheme = useGoldenTheme();
  const [offset, setOffset] = useState(0);
  const [filter, setFilter] = useState('');
  const [caseId, setCaseId] = useState<string>();
  const [chooserOpen, setChooserOpen] = useState(false);
  const load = useCallback((signal: AbortSignal) =>
    listFileParseDebugCases({ offset, limit: pageSize }, signal), [offset]);
  const query = useGoldenQuery(`navigator:${offset}`, load, onForbidden);
  const { pager } = usePageStepFocus(query.loading);
  const visible = directoryFilter(query.data ?? [], filter, item => [item.code, item.description]);

  // The selection owns the read even when the navigator moves between the sidebar and drawer.
  const loadRevisions = useCallback((signal: AbortSignal) =>
    caseId ? listFileParseDebugRevisions(caseId, signal) : Promise.resolve([]), [caseId]);
  const revisions = useGoldenQuery(caseId ? `navigator-revisions:${caseId}` : null, loadRevisions, onForbidden);

  function move(nextOffset: number) {
    setOffset(nextOffset);
    setFilter('');
    setCaseId(undefined);
  }

  function toggle(next: string) {
    if (caseId === next) {
      setCaseId(undefined);
    } else {
      onSelecting();
      setCaseId(next);
    }
  }

  const content = <>
    <Typography.Title level={2} className="console-section-heading">当前样本</Typography.Title>
    <Input aria-label="筛选本页样本" placeholder="筛选本页样本" prefix={<SearchOutlined aria-hidden />}
      allowClear value={filter} onChange={event => setFilter(event.target.value)} />
    <div className="golden-sample-feedback">
      <QueryFeedback query={query} />
    </div>
    {visible.map(item => {
      const expanded = item.caseId === caseId;
      const current = selected?.caseId === item.caseId;
      return <Fragment key={item.caseId}>
        <Button aria-label={`打开样例 ${item.code}`} aria-expanded={expanded} block
          className="golden-sample-item" type={current || expanded ? 'primary' : 'text'} ghost={current || expanded}
          onClick={() => toggle(item.caseId)}>
          <span>
            <strong>打开样例 {item.code}</strong>
            <small>{item.description || (item.archived ? '已归档' : '选择 Golden 版本')}</small>
          </span>
        </Button>
        {expanded && <div className="golden-sample-revisions">
          <QueryFeedback query={revisions} />
          {revisions.data && (revisions.data.length ? (
            <Select aria-label="工作区 Golden 版本" placeholder="选择不可变版本" style={{ width: '100%' }}
              value={current ? selected.revisionId : undefined}
              options={revisions.data.map(revision => ({
                value: revision.revisionId, label: `Golden v${revision.revisionNo}`
              }))}
              onChange={id => {
                const revision = revisions.data?.find(item => item.revisionId === id);
                if (!revision) return;
                onSelect(revision);
                setChooserOpen(false);
              }}
            />
          ) : <Typography.Text type="secondary">此样本尚无版本，请在样本库建立 Golden。</Typography.Text>)}
        </div>}
      </Fragment>;
    })}
    {query.data && !visible.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={filter.trim() ? '本页没有匹配样本' : '本页没有可见样例'} />}
    <Space wrap className="golden-pagination" {...pager}>
      <Button size="small" disabled={offset === 0 || query.loading} onClick={() => move(offset - pageSize)}>上一页样本</Button>
      <Button size="small" disabled={query.loading} onClick={() => move(offset + pageSize)}>下一页样本</Button>
      <Typography.Text type="secondary" role="status" aria-busy={query.loading}>第 {offset / pageSize + 1} 页 · 授权过滤可能产生空页</Typography.Text>
    </Space>
  </>;

  return <>
    <Button className="golden-sample-switch" onClick={() => setChooserOpen(true)}>切换样本与版本</Button>
    <aside className={`golden-workspace-samples${query.error ? ' golden-sample-error' : ''}`}
      aria-label="样本与版本">
      {!chooserOpen && content}
    </aside>
    <DetailDrawer title="样本与版本" style={goldenTheme} open={chooserOpen} width="min(380px, calc(100vw - 24px))"
      onClose={() => setChooserOpen(false)}>
      {chooserOpen && content}
    </DetailDrawer>
  </>;
}
