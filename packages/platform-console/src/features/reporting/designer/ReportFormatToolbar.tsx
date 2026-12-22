import {
  AlignCenterOutlined,
  AlignLeftOutlined,
  AlignRightOutlined,
  BgColorsOutlined,
  BoldOutlined,
  BorderOutlined,
  ClearOutlined,
  FieldNumberOutlined,
  FormatPainterOutlined,
  ItalicOutlined,
  MergeCellsOutlined,
  SplitCellsOutlined,
  VerticalAlignBottomOutlined,
  VerticalAlignMiddleOutlined,
  VerticalAlignTopOutlined
} from '@ant-design/icons';
import { Button, Dropdown, Space, Tooltip } from 'antd';
import type { MenuProps } from 'antd';
import type { ButtonProps } from 'antd/es/button';
import type { ReactNode } from 'react';

import type { ReportCellStyle } from '../../../entities/reporting/definitionTypes';
import { reportCellBorderOptions, reportCellFillOptions } from './reportCellStyleOptions';

type ReportFormatToolbarProps = {
  compact?: boolean;
  style?: ReportCellStyle;
  disabled: boolean;
  hasSelection: boolean;
  canMerge: boolean;
  canCopyFormat: boolean;
  canPasteFormat: boolean;
  onStyleChange: (patch: Partial<ReportCellStyle>) => void;
  onCopyFormat: () => void;
  onPasteFormat: () => void;
  onClearFormat: () => void;
  onMerge: () => void;
  onUnmerge: () => void;
};

type FormatAction = {
  label: string;
  icon: ReactNode;
  tooltip?: string;
  active?: boolean;
  disabled: boolean;
  onClick: () => void;
};

export function ReportFormatToolbar({
  compact = false,
  style,
  disabled,
  hasSelection,
  canMerge,
  canCopyFormat,
  canPasteFormat,
  onStyleChange,
  onCopyFormat,
  onPasteFormat,
  onClearFormat,
  onMerge,
  onUnmerge
}: ReportFormatToolbarProps) {
  const styleDisabled = disabled || style === undefined;
  const selectionDisabled = disabled || !hasSelection;
  const fillMenu: MenuProps = {
    selectedKeys: style === undefined ? [] : [style.fill],
    items: reportCellFillOptions.map((option) => ({
      key: option.value,
      label: (
        <span className="report-designer-format-menu-item">
          <span className="report-designer-format-swatch" style={{ background: option.color }} />
          {option.label}
        </span>
      )
    })),
    onClick: ({ key }) => onStyleChange({ fill: key as ReportCellStyle['fill'] })
  };
  const borderMenu: MenuProps = {
    selectedKeys: style === undefined ? [] : [style.border],
    items: reportCellBorderOptions.map((option) => ({ key: option.value, label: option.label })),
    onClick: ({ key }) => onStyleChange({ border: key as ReportCellStyle['border'] })
  };
  const numberFormatMenu: MenuProps = {
    selectedKeys: style?.numberFormat === undefined || style.numberFormat === null ? [] : [style.numberFormat],
    items: ['#,##0', '#,##0.00', '0%', '0.00%'].map((format) => ({ key: format, label: format })),
    onClick: ({ key }) => onStyleChange({ numberFormat: String(key) })
  };
  const dateFormatMenu: MenuProps = {
    selectedKeys: style?.dateFormat === undefined || style.dateFormat === null ? [] : [style.dateFormat],
    items: ['yyyy-MM-dd', 'yyyy-MM-dd HH:mm'].map((format) => ({ key: format, label: format })),
    onClick: ({ key }) => onStyleChange({ dateFormat: String(key) })
  };
  const formatGroups: Array<{ label: string; actions: FormatAction[] }> = [
    {
      label: '水平对齐',
      actions: [
        { label: '左对齐', icon: <AlignLeftOutlined />, active: style?.horizontalAlignment === 'LEFT', disabled: styleDisabled, onClick: () => onStyleChange({ horizontalAlignment: 'LEFT' }) },
        { label: '居中对齐', icon: <AlignCenterOutlined />, active: style?.horizontalAlignment === 'CENTER', disabled: styleDisabled, onClick: () => onStyleChange({ horizontalAlignment: 'CENTER' }) },
        { label: '右对齐', icon: <AlignRightOutlined />, active: style?.horizontalAlignment === 'RIGHT', disabled: styleDisabled, onClick: () => onStyleChange({ horizontalAlignment: 'RIGHT' }) }
      ]
    },
    {
      label: '垂直对齐',
      actions: [
        { label: '顶端对齐', icon: <VerticalAlignTopOutlined />, active: style?.verticalAlignment === 'TOP', disabled: styleDisabled, onClick: () => onStyleChange({ verticalAlignment: 'TOP' }) },
        { label: '垂直居中', icon: <VerticalAlignMiddleOutlined />, active: style?.verticalAlignment === 'MIDDLE', disabled: styleDisabled, onClick: () => onStyleChange({ verticalAlignment: 'MIDDLE' }) },
        { label: '底端对齐', icon: <VerticalAlignBottomOutlined />, active: style?.verticalAlignment === 'BOTTOM', disabled: styleDisabled, onClick: () => onStyleChange({ verticalAlignment: 'BOTTOM' }) }
      ]
    },
    {
      label: '单元格格式',
      actions: [
        { label: '复制格式', tooltip: canCopyFormat ? '复制当前单元格格式' : '请选择已有语义单元格', icon: <FormatPainterOutlined />, disabled: disabled || !canCopyFormat, onClick: onCopyFormat },
        { label: '粘贴格式', tooltip: canPasteFormat ? '粘贴格式到当前选区' : '请先复制格式', icon: <FormatPainterOutlined rotate={180} />, disabled: disabled || !canPasteFormat, onClick: onPasteFormat },
        { label: '清除格式', tooltip: styleDisabled ? '请选择可编辑区域' : '清除当前选区格式', icon: <ClearOutlined />, disabled: styleDisabled, onClick: onClearFormat }
      ]
    },
    {
      label: '合并',
      actions: [
        { label: '合并单元格', tooltip: canMerge ? '合并当前选区' : '请选择多个单元格', icon: <MergeCellsOutlined />, disabled: !canMerge, onClick: onMerge },
        { label: '取消合并', tooltip: selectionDisabled ? '请选择可编辑区域' : '取消当前选区内的合并', icon: <SplitCellsOutlined />, disabled: selectionDisabled, onClick: onUnmerge }
      ]
    }
  ];
  const advancedFormatMenu: MenuProps = {
    selectable: true,
    selectedKeys: formatGroups.flatMap(({ actions }) => actions.filter(({ active }) => active).map(({ label }) => label)),
    items: formatGroups.map(({ label, actions }) => ({
      type: 'group',
      key: label,
      label,
      children: actions.map(({ label, icon, disabled, onClick }) => ({ key: label, label, icon, disabled, onClick }))
    }))
  };

  return (
    <div className="report-designer-format-toolbar" aria-label="设计格式工具栏">
      <Space size={compact ? 4 : 8} wrap>
        <Space.Compact>
          <FormatIconButton
            tooltip="粗体"
            aria-label="粗体"
            icon={<BoldOutlined />}
            disabled={styleDisabled}
            type={style?.bold === true ? 'primary' : 'default'}
            onClick={() => onStyleChange({ bold: style?.bold !== true })}
          />
          <FormatIconButton
            tooltip="斜体"
            aria-label="斜体"
            icon={<ItalicOutlined />}
            disabled={styleDisabled}
            type={style?.italic === true ? 'primary' : 'default'}
            onClick={() => onStyleChange({ italic: style?.italic !== true })}
          />
        </Space.Compact>
        <Space.Compact>
          <Dropdown disabled={styleDisabled} menu={fillMenu} trigger={['click']}>
            <Tooltip title={styleDisabled ? '请选择可编辑单元格' : '填充色'} mouseEnterDelay={0} mouseLeaveDelay={0}>
              <span className="report-designer-toolbar-tooltip-target">
                <Button aria-label="填充色" icon={<BgColorsOutlined />} disabled={styleDisabled} />
              </span>
            </Tooltip>
          </Dropdown>
          <Dropdown disabled={styleDisabled} menu={borderMenu} trigger={['click']}>
            <Tooltip title={styleDisabled ? '请选择可编辑单元格' : '边框'} mouseEnterDelay={0} mouseLeaveDelay={0}>
              <span className="report-designer-toolbar-tooltip-target">
                <Button aria-label="边框" icon={<BorderOutlined />} disabled={styleDisabled} />
              </span>
            </Tooltip>
          </Dropdown>
        </Space.Compact>
        <Space.Compact>
          <Dropdown disabled={styleDisabled} menu={numberFormatMenu} trigger={['click']}>
            <Tooltip title={styleDisabled ? '请选择可编辑单元格' : '数字格式'} mouseEnterDelay={0} mouseLeaveDelay={0}>
              <span className="report-designer-toolbar-tooltip-target">
                <Button aria-label="数字格式" icon={<FieldNumberOutlined aria-hidden />} disabled={styleDisabled} />
              </span>
            </Tooltip>
          </Dropdown>
          <Dropdown disabled={styleDisabled} menu={dateFormatMenu} trigger={['click']}>
            <Tooltip title={styleDisabled ? '请选择可编辑单元格' : '日期格式'} mouseEnterDelay={0} mouseLeaveDelay={0}>
              <span className="report-designer-toolbar-tooltip-target">
                <Button autoInsertSpace={false} aria-label="日期格式" disabled={styleDisabled}>日期</Button>
              </span>
            </Tooltip>
          </Dropdown>
        </Space.Compact>
        {compact ? (
          <Dropdown autoFocus overlayClassName="report-designer-format-overflow" menu={advancedFormatMenu} trigger={['click']}>
            <Button autoInsertSpace={false} aria-label="更多格式" aria-haspopup="menu" disabled={disabled}>更多</Button>
          </Dropdown>
        ) : formatGroups.map(({ label, actions }) => (
          <Space.Compact key={label}>
            {actions.map((action) => (
              <FormatIconButton
                key={action.label}
                tooltip={action.tooltip ?? action.label}
                aria-label={action.label}
                icon={action.icon}
                disabled={action.disabled}
                type={action.active === true ? 'primary' : 'default'}
                onClick={action.onClick}
              />
            ))}
          </Space.Compact>
        ))}
      </Space>
    </div>
  );
}

type FormatIconButtonProps = ButtonProps & {
  tooltip: string;
};

function FormatIconButton({ tooltip, ...buttonProps }: FormatIconButtonProps) {
  return (
    <Tooltip title={tooltip} mouseEnterDelay={0} mouseLeaveDelay={0}>
      <span className="report-designer-toolbar-tooltip-target">
        <Button {...buttonProps} aria-label={buttonProps['aria-label'] ?? tooltip} />
      </span>
    </Tooltip>
  );
}
