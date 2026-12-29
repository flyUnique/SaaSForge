import { maxInt32 } from '../../../shared/utils/int32';
import { acceptanceField } from './fileParseFlowEditorDiagnostics';
import { Input, InputNumber, Space, Switch, Typography } from 'antd';
import type { FileParseFlowAcceptance } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
import { FileParseEvalEditor } from './FileParseEvalEditor';
import { defaultFlowCondition } from './fileParseToolFlowModel';
export function FileParseFlowAcceptanceEditor({
  label,
  branchIndex = 0,
  value,
  onChange,
  providers,
  disabled,
  onValidityChange
}: {
  label: string;
  branchIndex?: number;
  value: FileParseFlowAcceptance;
  onChange: (value: FileParseFlowAcceptance) => void;
  providers: FileParseExpressionProvider[];
  disabled?: boolean;
  onValidityChange?: (valid: boolean) => void;
}) {
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text>必需路径（每行一个 JSON Pointer）</Typography.Text>
      <Input.TextArea
        aria-label={`${label} 必需路径`}
        value={(value.requiredPaths ?? []).join('\n')}
        disabled={disabled}
        onChange={(event) =>
          onChange({
            ...value,
            requiredPaths: event.target.value
              ? event.target.value.split('\n')
              : []
          })
        }
      />
      <Space wrap>
        最少字段数
        <InputNumber
          aria-label={`${label} 最少字段数`}
          data-flow-field={acceptanceField(branchIndex, 'minimumFieldCount')}
          inputMode="numeric"
          aria-valuemin={0}
          aria-valuemax={maxInt32}
          value={value.minimumFieldCount ?? null}
          disabled={disabled}
          onChange={(minimumFieldCount) => {
            const rest = { ...value };
            delete rest.minimumFieldCount;
            onChange(
              minimumFieldCount === null ? rest : { ...rest, minimumFieldCount }
            );
          }}
        />
        最少文本长度
        <InputNumber
          aria-label={`${label} 最少文本长度`}
          data-flow-field={acceptanceField(branchIndex, 'minimumTextLength')}
          inputMode="numeric"
          aria-valuemin={0}
          aria-valuemax={maxInt32}
          value={value.minimumTextLength ?? null}
          disabled={disabled}
          onChange={(minimumTextLength) => {
            const rest = { ...value };
            delete rest.minimumTextLength;
            onChange(
              minimumTextLength === null ? rest : { ...rest, minimumTextLength }
            );
          }}
        />
      </Space>
      <Input
        aria-label={`${label} 最低置信度`}
        data-flow-field={acceptanceField(branchIndex, 'minimumConfidence')}
        placeholder="0–1，留空不限制"
        value={value.minimumConfidence ?? ''}
        disabled={disabled}
        onChange={(event) => {
          const rest = { ...value };
          delete rest.minimumConfidence;
          onChange(
            event.target.value
              ? { ...rest, minimumConfidence: event.target.value }
              : rest
          );
        }}
      />
      <Space>
        表达式验收
        <Switch
          aria-label={`${label} 表达式验收`}
          checked={Boolean(value.expression)}
          disabled={disabled}
          onChange={(checked) => {
            const rest = { ...value };
            delete rest.expression;
            onChange(
              checked ? { ...rest, expression: defaultFlowCondition() } : rest
            );
          }}
        />
      </Space>
      {value.expression ? (
        <FileParseEvalEditor
          label={`${label} 验收`}
          value={value.expression}
          onChange={(expression) => onChange({ ...value, expression })}
          providers={providers}
          disabled={disabled}
          onValidityChange={onValidityChange}
        />
      ) : null}
    </Space>
  );
}
