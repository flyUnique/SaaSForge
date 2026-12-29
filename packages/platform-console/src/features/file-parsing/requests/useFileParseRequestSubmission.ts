import { useEffect, useRef, useState } from 'react';
import type { FormInstance } from 'antd';
import type { FileParseDebugSubmissionResult, SubmitFileParseDebugRequestPayload } from '../../../entities/file-parsing/types';
import { directUploadFile } from '../../../shared/api/fileApi';
import type { FileAsset } from '../../../shared/api/fileApi';
import { submitFileParseDebugRequest } from '../../../shared/api/fileParsingApi';

export type FileParseRequestForm = { profileCode?: string; bizType: string; bizId: string; bizRole: string; idempotencyKey: string; priority: number; files: File[] };
export type FileParseRequestCreated = FileParseDebugSubmissionResult & { profileCode: string };
export function useFileParseRequestSubmission(form: FormInstance<FileParseRequestForm>, onSubmitted: (result: FileParseRequestCreated) => void | Promise<void>) {
  const controller = useRef<AbortController>();
  const batch = useRef<{ files: File[]; binding: string; assets: FileAsset[] }>();
  const command = useRef<SubmitFileParseDebugRequestPayload>();
  const accepted = useRef<FileParseRequestCreated>();
  const [uploadedFiles, setUploadedFiles] = useState<FileAsset[]>([]);
  const [error, setError] = useState<string>();
  const [result, setResult] = useState<FileParseRequestCreated>();
  const [resultNotice, setResultNotice] = useState<string>();
  useEffect(() => () => controller.current?.abort(), []);
  function clearUploads() {
    batch.current = undefined;
    setUploadedFiles([]);
    setError(undefined);
  }
  async function submit(current: () => boolean) {
    if (accepted.current) return;
    setError(undefined);
    // The editor owns validation feedback and the single in-flight submission.
    const values = command.current ? undefined : await form.validateFields();
    if (!current()) return;
    try {
      if (values) {
        const snapshot = [...values.files];
        const bizType = values.bizType.trim(), bizId = values.bizId.trim(), role = values.bizRole.trim();
        const binding = JSON.stringify([bizType, bizId, role]);
        const previous = batch.current;
        const active = previous?.binding === binding && previous.files.length === snapshot.length && previous.files.every((file,index) => file === snapshot[index])
          ? previous : { files: snapshot, binding, assets: [] };
        batch.current = active;
        controller.current = new AbortController();
        for (let index=active.assets.length; index<snapshot.length; index++) {
          if (!current()) return;
          const asset = await directUploadFile(snapshot[index], { filePurpose: 'FILE_PARSE_DEBUG', bizType, bizId, bizRole: `${role}_${index+1}`, visibility: 'INTERNAL', sensitivityLevel: 'INTERNAL' }, controller.current.signal);
          if (!current()) return;
          active.assets.push(asset); setUploadedFiles([...active.assets]);
        }
        if (!current()) return;
        command.current = { profileCode: values.profileCode!.trim(), bizType, bizId,
          files: active.assets.map((asset,index) => ({ fileCode: asset.fileCode, clientFileId: snapshot[index].name, bizRole: `${role}_${index+1}` })),
          idempotencyKey: values.idempotencyKey.trim(), priority: values.priority };
      }
      if (!command.current) return;
      const next = await submitFileParseDebugRequest(command.current);
      if (!current()) return;
      const created = { ...next, profileCode: command.current.profileCode };
      accepted.current = created; setResult(created);
      try { await onSubmitted(created); }
      catch { if (current()) setResultNotice('请求已受理，列表暂时未能刷新；请按请求编号查询。'); }
    } catch (failure) {
      if (current()) setError(failure instanceof Error ? failure.message : '上传或提交失败，输入已保留');
    }
  }
  return { clearUploads, submit, uploadedFiles, error, result, resultNotice, frozen: Boolean(command.current) };
}
