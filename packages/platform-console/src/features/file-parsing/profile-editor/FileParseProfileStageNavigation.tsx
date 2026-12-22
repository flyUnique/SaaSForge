import { Button, Grid, Select, Space, Switch, Tag, Typography } from 'antd';
import { fileParseStageCodes, type FileParseCapabilityCatalog, type FileParseStageCode } from '../../../entities/file-parsing/types';
import { REQUIRED_STAGES, processorsForStage, stageLabel } from './fileParseProfileEditorOptions';

export function FileParseProfileStageNavigation({ selected, onSelect, enabled, onToggle, catalog, disabled }: {
  selected: FileParseStageCode; onSelect: (stage: FileParseStageCode) => void; enabled: (stage: FileParseStageCode) => boolean;
  onToggle: (stage: FileParseStageCode, value: boolean) => void; catalog?: FileParseCapabilityCatalog; disabled: boolean;
}) {
  const screens = Grid.useBreakpoint();
  function toggle(stage: FileParseStageCode) {
    return <Switch aria-label={`启用${stageLabel(stage)}阶段`} checked={enabled(stage)} checkedChildren="开启" unCheckedChildren="关闭"
      disabled={disabled || REQUIRED_STAGES.has(stage) || (!enabled(stage) && processorsForStage(catalog, stage).length === 0)}
      onChange={value => onToggle(stage, value)} />;
  }
  if (!screens.md) return <div className="file-parse-profile-stage-mobile">
    <div className="file-parse-profile-stage-mobile__selection"><Typography.Text>处理阶段</Typography.Text>
      <Select aria-label="当前处理阶段" disabled={false} value={selected} onChange={onSelect} showSearch optionFilterProp="label" notFoundContent="暂无阶段" style={{ flex: 1, minWidth: 0 }}
        options={fileParseStageCodes.map((stage, index) => ({ value: stage, label: `${index + 1}. ${stageLabel(stage)}` }))} />
    </div>
    <Space wrap>{toggle(selected)}{REQUIRED_STAGES.has(selected) && <Tag>必选阶段</Tag>}</Space>
  </div>;
  return <nav aria-label="处理阶段"><ul className="file-parse-profile-stage-list">{fileParseStageCodes.map((stage, index) => <li key={stage}>
    <Button type="text" disabled={false} className="file-parse-profile-stage-choice" aria-label={`选择${stageLabel(stage)}阶段`}
      aria-current={stage === selected ? 'step' : undefined} onClick={() => onSelect(stage)}>{index + 1}. {stageLabel(stage)}{REQUIRED_STAGES.has(stage) && <Typography.Text type="secondary"> · 必选</Typography.Text>}</Button>
    {toggle(stage)}
  </li>)}</ul></nav>;
}
