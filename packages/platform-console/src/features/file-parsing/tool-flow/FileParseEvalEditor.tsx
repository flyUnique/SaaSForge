import { useEffect, useRef, useState } from 'react';
import { Alert, Input, Select, Space, Typography } from 'antd';
import type { FileParseFlowEval } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
import {
  FileParseNamedBindings,
  type FileParseEvalInput
} from './FileParseFlowBindingEditor';
export function FileParseEvalEditor({
  label,
  value,
  providers,
  onChange,
  disabled,
  onValidityChange
}: {
  label: string;
  value: FileParseFlowEval;
  providers: FileParseExpressionProvider[];
  onChange: (value: FileParseFlowEval) => void;
  disabled?: boolean;
  onValidityChange?: (valid: boolean) => void;
}) {
  const key = (
    definition:
      | FileParseFlowEval['definition']
      | FileParseExpressionProvider['coordinates']
  ) =>
    `${definition.providerCode}/${definition.providerContractVersion}/${definition.dialectVersion}`;
  const selected = providers.find(
    (provider) => key(provider.coordinates) === key(value.definition)
  );
  const [inputsValid, setInputsValid] = useState(true);
  const notify = useRef(onValidityChange);
  notify.current = onValidityChange;
  const supported = Boolean(
    selected?.capabilities.supportedResultTypes.includes(value.resultType)
  );
  useEffect(
    () =>
      notify.current?.(
        supported && inputsValid && Boolean(value.definition.source.trim())
      ),
    [supported, inputsValid, value.definition.source]
  );
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Typography.Text>{label} EVAL</Typography.Text>
      <Select
        aria-label={`${label} 表达式 Provider`}
        value={key(value.definition)}
        disabled={disabled}
        style={{ minWidth: 200, maxWidth: '100%' }}
        options={providers.map((provider) => ({
          value: key(provider.coordinates),
          label: key(provider.coordinates)
        }))}
        onChange={(next) => {
          const provider = providers.find(
            (item) => key(item.coordinates) === next
          );
          if (provider)
            onChange({
              ...value,
              definition: {
                ...provider.coordinates,
                source: value.definition.source
              },
              resultType: provider.capabilities.supportedResultTypes.includes(
                value.resultType
              )
                ? value.resultType
                : provider.capabilities.supportedResultTypes[0]
            });
        }}
      />
      <Select
        aria-label={`${label} 结果类型`}
        value={value.resultType}
        disabled={disabled}
        options={(selected?.capabilities.supportedResultTypes ?? []).map(
          (type) => ({ value: type, label: type })
        )}
        onChange={(resultType) => onChange({ ...value, resultType })}
      />
      {!supported ? (
        <Alert
          type="error"
          message="当前 Provider 不支持此结果类型，需选择已注册能力"
        />
      ) : null}
      <Input.TextArea
        aria-label={`${label} 表达式`}
        value={value.definition.source}
        disabled={disabled}
        autoSize={{ minRows: 2, maxRows: 8 }}
        onChange={(event) =>
          onChange({
            ...value,
            definition: { ...value.definition, source: event.target.value }
          })
        }
      />
      <Typography.Text type="secondary">
        表达式只能读取下方具名输入。条件和质量验收必须返回 BOOLEAN。
      </Typography.Text>
      <FileParseNamedBindings
        label={`${label} 输入`}
        primitiveOnly
        value={value.inputs}
        providers={providers}
        disabled={disabled}
        onValidityChange={setInputsValid}
        onChange={(inputs) =>
          onChange({
            ...value,
            inputs: inputs as Record<string, FileParseEvalInput>
          })
        }
      />
    </Space>
  );
}
