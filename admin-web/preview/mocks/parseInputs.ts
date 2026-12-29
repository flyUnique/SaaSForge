import type {
  FileParseArtifact,
  SubmitFileParseDebugRequestPayload
} from '../../../packages/platform-console/src/entities/file-parsing/types';
import type { createFilesDemo } from './files';
import { isPositiveInt32 } from '../../../packages/platform-console/src/shared/utils/int32';
import { checksum, MockFailure } from './runtime';

export type RequestArtifact = Omit<FileParseArtifact, 'sizeBytes'> & { sizeBytes: string };
export type ParseInputFiles = Pick<ReturnType<typeof createFilesDemo>, 'boundUpload'>;

/** The debug API accepts a nonnegative Java Integer. The console offers a narrower 0–100 range. */
export function parseRequestPriority(value: unknown) {
  const priority = value ?? 0;
  if (priority !== 0 && !isPositiveInt32(priority)) throw new MockFailure('优先级必须是非负整数');
  return priority;
}

export async function resolveInputs(
  { files, bizType, bizId }: SubmitFileParseDebugRequestPayload,
  storage: ParseInputFiles
) {
  if (!files.length) throw new MockFailure('请至少选择一个本地文件');
  return Promise.all(
    files.map(async ({ fileCode, bizRole }) => {
      const upload = await storage.boundUpload(fileCode, { filePurpose: 'FILE_PARSE_DEBUG', bizType, bizId, bizRole });
      const source = upload.read();
      return {
        fileCode,
        upload,
        contentType: source.type || 'application/octet-stream',
        sizeBytes: String(source.size),
        checksumSha256: await checksum(await source.arrayBuffer())
      };
    })
  );
}

export type ParseInputs = Awaited<ReturnType<typeof resolveInputs>>;

export function inputArtifacts(requestId: string, createdAt: string, inputs: ParseInputs): RequestArtifact[] {
  return inputs.map(({ fileCode, contentType, sizeBytes, checksumSha256 }, index) => ({
    createdAt,
    artifactId: requestId + '80' + (index + 1),
    inputItemId: requestId + '50' + (index + 1),
    artifactRole: 'INPUT',
    fileCode,
    contentType,
    sizeBytes,
    checksumSha256,
    groupable: true,
    restricted: false,
    safeSummary: {}
  }));
}
