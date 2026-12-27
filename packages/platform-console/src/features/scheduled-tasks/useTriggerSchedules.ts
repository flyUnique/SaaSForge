import { useCallback, useState } from 'react';
import type { ScheduledTaskSchedule } from '../../entities/scheduled-task/types';
import { DEFAULT_PAGE_SIZE } from '../../shared/api/pageTypes';
import { listScheduledTaskSchedules } from '../../shared/api/scheduledTaskApi';
import { optionId, usePagedOptions } from '../../shared/hooks/usePagedOptions';
import { resourceSelectMenu } from '../../shared/ui/resourceSelectMenu';

// Trigger records reference plans by ID. The schedules table may be filtered or on another page.
export function useTriggerSchedules(active: boolean) {
  const [keyword, setKeyword] = useState('');
  const [selected, setSelected] = useState<ScheduledTaskSchedule>();
  const load = useCallback((pageNo: number, signal: AbortSignal) => listScheduledTaskSchedules({
    pageNo, pageSize: DEFAULT_PAGE_SIZE, keyword: keyword || undefined
  }, signal), [keyword]);
  const { items, loading, loadMore, retry } = usePagedOptions(active ? load : undefined, optionId, keyword ? 240 : 0);
  const choices = selected && !keyword && !items.some(item => item.id === selected.id)
    ? [selected, ...items] : items;
  return {
    items: choices,
    loading,
    loadMore,
    retry,
    reset(schedule?: ScheduledTaskSchedule) { setKeyword(''); setSelected(schedule); },
    selectProps: {
      ...resourceSelectMenu({
        resourceName: '运行计划', emptyText: '没有匹配的运行计划', hasSelectable: choices.length > 0, loading, retry, loadMore
      }),
      filterOption: false,
      onSearch: (value: string) => setKeyword(value.trim()),
      onOpenChange: (open: boolean) => { if (!open) setKeyword(''); },
      onChange: (id?: string) => setSelected(choices.find(item => item.id === id)),
      options: choices.map(item => ({ label: item.scheduleName, value: item.id }))
    }
  };
}
