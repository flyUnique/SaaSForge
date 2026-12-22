import { Alert, Button, Input, Select, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
import type { FileParsingToolDebugApi } from '../../../shared/api/fileParsingToolDebugApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { ToolDebugSourceEditor } from './ToolDebugSourceEditor';
import { toolDebugError } from './useFileParseToolDebug';

function declaredResultType(outputSchema: Record<string, unknown>) {
  const properties = outputSchema.properties;
  const value = properties && typeof properties === 'object' && !Array.isArray(properties) ? (properties as Record<string, unknown>).value : undefined;
  const type = value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>).type : undefined;
  return type === 'boolean' ? 'BOOLEAN' : type === 'number' ? 'NUMBER' : type === 'string' ? 'STRING' : undefined;
}
export function ToolDebugExpressionFields({ api, outputSchema, disabled, onChange, onValidityChange, onDirty }: { api: FileParsingToolDebugApi; outputSchema: Record<string, unknown>; disabled: boolean; onChange: (source: string) => void; onValidityChange: (value: boolean) => void; onDirty: () => void }) {
  const epoch = useRequestEpoch();
  const [providers, setProviders] = useState<FileParseExpressionProvider[]>();
  const [providerKey, setProviderKey] = useState<string>();
  const [source, setSource] = useState('');
  const resultType = declaredResultType(outputSchema);
  const compatibleProviders = providers?.filter(item => resultType && item.capabilities.supportedResultTypes.includes(resultType));
  const provider = compatibleProviders?.find(item => JSON.stringify(item.coordinates) === providerKey);
  const [inputSchema, setInputSchema] = useState('{"type":"object","properties":{}}');
  const [schemaValid, setSchemaValid] = useState(true);
  const [error, setError] = useState<string>();
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    const current = epoch.begin('providers'), controller = new AbortController();
    void api.expressionProviders(controller.signal).then(value => { if (current()) { setProviders(value); setError(undefined); } }).catch(failure => { if (current()) setError(toolDebugError(failure)); });
    return () => { controller.abort(); epoch.invalidate('providers'); };
  }, [api, epoch, revision]);
  useEffect(() => {
    const valid = !!resultType && !!provider && !!source.trim() && schemaValid && !error;
    onValidityChange(valid);
    if (valid) onChange(`{"definition":${JSON.stringify({ ...provider!.coordinates, source })},"resultType":${JSON.stringify(resultType)},"inputSchema":${inputSchema}}`);
  }, [provider, source, resultType, inputSchema, schemaValid, error, onChange, onValidityChange]);
  return <Space direction="vertical" style={{ width: '100%' }}>
    {error && <Alert type="error" message={error} action={<Button onClick={() => setRevision(value => value + 1)}>重试表达式目录</Button>} />}
    {!resultType && <Alert type="warning" message="工具未声明可用的表达式结果类型" />}
    {resultType && compatibleProviders?.length === 0 && <Alert type="warning" message={`当前没有支持 ${resultType} 的表达式提供者`} />}
    <Typography.Text strong>表达式定义</Typography.Text>
    <Select aria-label="表达式提供者" style={{ width: '100%' }} disabled={disabled || !!error || !resultType} placeholder="选择已注册的表达式提供者" value={provider ? providerKey : undefined} options={compatibleProviders?.map(item => ({ value: JSON.stringify(item.coordinates), label: `${item.coordinates.providerCode} · ${item.coordinates.providerContractVersion} · ${item.coordinates.dialectVersion}` }))} onChange={value => { onDirty(); setProviderKey(value); }} />
    <Input.TextArea aria-label="表达式源码" disabled={disabled} value={source} placeholder="填写所选提供者支持的表达式" autoSize={{ minRows: 3, maxRows: 10 }} onChange={event => { onDirty(); setSource(event.target.value); }} />
    <Select aria-label="表达式结果类型" style={{ width: '100%' }} value={resultType} disabled={disabled || !resultType} options={resultType ? [{ value: resultType, label: resultType }] : []} />
    <ToolDebugSourceEditor label="变量结构" value={inputSchema} disabled={disabled} onChange={setInputSchema} onValidityChange={setSchemaValid} onDirty={onDirty} />
    <Typography.Text type="secondary">测试输入填写变量对象；结果类型由当前工具声明，表达式由真实提供者编译和求值。</Typography.Text>
  </Space>;
}
