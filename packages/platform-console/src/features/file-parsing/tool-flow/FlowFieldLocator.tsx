import { Button, Input, type InputRef, Space, Typography } from 'antd';
import { useId, useRef, useState } from 'react';
import { isJsonPointer } from '../../../shared/utils/jsonSource';

export type LocateFlowField = (pointer: string) => string | undefined;

export function FlowFieldLocator({ onLocate }: { onLocate: LocateFlowField }) {
  const [pointer, setPointer] = useState('');
  const [failure, setFailure] = useState<string>();
  const input = useRef<InputRef>(null);
  const messageId = useId();
  const valid = isJsonPointer(pointer);
  const message = valid
    ? failure
    : 'JSON Pointer 需以 / 开头，~ 仅能写作 ~0 或 ~1。留空可定位完整输出。';
  function locate() {
    if (!valid) return;
    const error = onLocate(pointer);
    setFailure(error);
    if (error) input.current?.focus();
  }
  return (
    <>
      <Space wrap>
        <Input
          ref={input}
          aria-label="结果字段 JSON Pointer"
          placeholder="/fields/code，留空定位完整输出"
          value={pointer}
          aria-invalid={!!message}
          aria-describedby={message ? messageId : undefined}
          status={message ? 'error' : undefined}
          onChange={(event) => {
            setPointer(event.target.value);
            setFailure(undefined);
          }}
          onPressEnter={(event) => {
            if (event.nativeEvent.isComposing || event.keyCode === 229) return;
            event.preventDefault();
            locate();
          }}
        />
        <Button disabled={!valid} onClick={locate}>
          定位结果字段
        </Button>
      </Space>
      {message && (
        <Typography.Paragraph id={messageId} role="alert" type="danger">
          {message}
        </Typography.Paragraph>
      )}
    </>
  );
}
