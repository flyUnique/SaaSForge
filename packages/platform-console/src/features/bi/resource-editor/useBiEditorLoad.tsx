import { Alert, Button } from 'antd';
import { useEffect, useState } from 'react';

type LoadEditor = (isActive: () => boolean) => Promise<boolean>;

/** A retry repeats only the current read. Editors keep ownership of unsaved fields and write errors. */
export function useBiEditorLoad(versionId: string | undefined, label: string, load: LoadEditor) {
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<{ load: LoadEditor; error?: string }>();

  useEffect(() => {
    let active = true;
    setResult(undefined);
    void load(() => active).then(
      (complete) => {
        if (active && complete) setResult({ load });
      },
      (caught: unknown) => {
        if (!active) return;
        const error = caught instanceof Error && caught.message.trim() ? caught.message : `${label}加载失败`;
        setResult({ load, error });
      }
    );
    return () => { active = false; };
  }, [load, label, attempt]);

  const current = result?.load === load ? result : undefined;
  const loaded = Boolean(current && !current.error);
  const initialReady = !versionId || loaded;
  const notice = current?.error ? (
    <Alert
      type="error"
      showIcon
      message={current.error}
      action={<Button size="small" onClick={() => setAttempt(value => value + 1)}>重试</Button>}
    />
  ) : !initialReady ? <Alert type="info" showIcon message={`正在加载${label}草稿…`} /> : null;

  return { initialReady, loaded, notice };
}
