import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Card, Modal, Spin, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useContext, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';

import type { FileParseArtifact } from '../../../entities/file-parsing/types';
import { FileParseArtifactAccess } from '../../../features/file-parsing/fileParseArtifactAccess';
import { readArtifactFieldEvidence, resolveArtifactRegion, type SourceHighlight } from '../../../features/file-parsing/fileParseSourceEvidence';
import { FileParseSourceEvidenceControls, FileParseSourceEvidenceImage } from '../../../features/file-parsing/FileParseSourceEvidencePreview';
import type { FileAccessUrl } from '../../../shared/api/fileApi';
import { createFileParseArtifactPreviewUrl } from '../../../shared/api/fileParsingApi';
import { getAuthSessionVersion, subscribeAuthSession } from '../../../shared/api/authSessionStorage';
import { FileParseSafeSummary } from './FileParseSafeSummary';
import './FileParseArtifactGraphPanel.css';

type FileParseArtifactGraphPanelProps = {
  requestId: string;
  artifacts: FileParseArtifact[];
};

type PreviewState = {
  loading?: boolean;
  access?: FileAccessUrl;
  error?: boolean;
};

const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
export function FileParseArtifactGraphPanel({ requestId, artifacts }: FileParseArtifactGraphPanelProps) {
  const session = useSyncExternalStore(subscribe, getAuthSessionVersion, getAuthSessionVersion);
  return <ArtifactGraphOwner key={JSON.stringify([session, requestId, artifacts])} requestId={requestId} artifacts={artifacts} session={session} />;
}

function ArtifactGraphOwner({ requestId, artifacts, session }: FileParseArtifactGraphPanelProps & { session: string | null }) {
  const mediaSource = useContext(FileParseArtifactAccess);
  const [previewByArtifactId, setPreviewByArtifactId] = useState<Record<string, PreviewState>>({});
  const previews = useRef<Record<string, PreviewState>>({});
  const pending = useRef(new Map<string, AbortController>());
  const pageButtons = useRef<HTMLElement>(null);
  const reload = useRef<HTMLButtonElement>(null);
  const mounted = useRef(true);
  const [activeArtifactId, setActiveArtifactId] = useState<string>();
  const [highlight, setHighlight] = useState<SourceHighlight>();
  const evidence = useMemo(() => readArtifactFieldEvidence(artifacts), [artifacts]);
  const previewableArtifacts = useMemo(
    () => artifacts.filter((artifact) => isPreviewableContent(artifact.contentType)),
    [artifacts]
  );
  const previewIndices = useMemo(
    () => new Map(previewableArtifacts.map((artifact, index) => [artifact.artifactId, index])),
    [previewableArtifacts]
  );
  const selectedPreviewIndex = activeArtifactId ? previewIndices.get(activeArtifactId) ?? -1 : -1;
  const activeIndex = selectedPreviewIndex >= 0 ? selectedPreviewIndex : 0;
  const activeArtifact = selectedPreviewIndex >= 0 ? previewableArtifacts[activeIndex] : undefined;
  const activePreview = activeArtifact ? previewByArtifactId[activeArtifact.artifactId] : undefined;
  const activeRegion = activeArtifact ? resolveArtifactRegion(activeArtifact, artifacts) : null;

  function updatePreview(artifactId: string, state: PreviewState) {
    previews.current = { ...previews.current, [artifactId]: state };
    setPreviewByArtifactId(previews.current);
  }

  async function loadPreview(artifact: FileParseArtifact, force = false) {
    if (pending.current.has(artifact.artifactId)) return;
    const access = previews.current[artifact.artifactId]?.access;
    if (!force && access && Date.parse(access.expiresAt) > Date.now()) return;
    const controller = new AbortController();
    pending.current.set(artifact.artifactId, controller);
    const valid = () => mounted.current && !controller.signal.aborted
      && pending.current.get(artifact.artifactId) === controller && session === getAuthSessionVersion();
    updatePreview(artifact.artifactId, { loading: true });
    try {
      const grant = await createFileParseArtifactPreviewUrl(requestId, artifact.artifactId, controller.signal);
      if (!valid()) return;
      if (grant.requestId !== requestId || grant.artifactId !== artifact.artifactId || grant.fileCode !== artifact.fileCode
        || !Number.isFinite(Date.parse(grant.expiresAt)) || Date.parse(grant.expiresAt) <= Date.now()) {
        throw new Error('Invalid file parse artifact preview');
      }
      updatePreview(artifact.artifactId, { access: { ...grant, url: mediaSource(grant), action: 'PREVIEW', method: 'GET', headers: {} } });
    } catch {
      if (valid()) updatePreview(artifact.artifactId, { error: true });
    } finally {
      if (pending.current.get(artifact.artifactId) === controller) pending.current.delete(artifact.artifactId);
    }
  }

  function selectArtifact(artifactId?: string, selectedHighlight?: SourceHighlight) {
    for (const [id, controller] of pending.current) {
      if (id === artifactId) continue;
      controller.abort();
      pending.current.delete(id);
      updatePreview(id, {});
    }
    setHighlight(selectedHighlight);
    setActiveArtifactId(artifactId);
    const artifact = previewableArtifacts.find(item => item.artifactId === artifactId);
    if (artifact) void loadPreview(artifact);
  }

  function selectHighlight(selected: SourceHighlight) {
    if (!hasPreview(selected.artifactId)) return;
    selectArtifact(selected.artifactId, selected);
  }

  function openArtifact(artifactId?: string) {
    selectArtifact(artifactId);
  }

  function hasPreview(artifactId: string) {
    return previewableArtifacts.some(artifact => artifact.artifactId === artifactId)
      && !previewByArtifactId[artifactId]?.error && !previewByArtifactId[artifactId]?.loading;
  }

  useEffect(() => {
    mounted.current = true;
    const active = pending.current;
    return () => {
      mounted.current = false;
      active.forEach(controller => controller.abort());
      active.clear();
    };
  }, []);

  function movePreview(offset: number) {
    if (!previewableArtifacts.length) {
      return;
    }
    const nextIndex = Math.min(Math.max(activeIndex + offset, 0), previewableArtifacts.length - 1);
    // At either end the paging button becomes disabled. Keep keyboard focus inside the preview.
    if (nextIndex === 0 || nextIndex === previewableArtifacts.length - 1) {
      pageButtons.current?.querySelectorAll('button')[nextIndex]?.focus();
    }
    openArtifact(previewableArtifacts[nextIndex]?.artifactId);
  }

  const columns: ColumnsType<FileParseArtifact> = [
    {
      title: '工件 ID',
      dataIndex: 'artifactId',
      width: 140
    },
    {
      title: '角色',
      dataIndex: 'artifactRole',
      width: 160
    },
    {
      title: '预览',
      key: 'preview',
      width: 150,
      render: (_, artifact) => (
        <ArtifactPreviewButton
          artifact={artifact}
          index={previewIndices.get(artifact.artifactId)}
          state={previewByArtifactId[artifact.artifactId]}
          onOpen={() => openArtifact(artifact.artifactId)}
        />
      )
    },
    {
      title: '内容类型',
      dataIndex: 'contentType',
      width: 160
    },
    {
      title: '页',
      key: 'page',
      width: 120,
      render: (_, artifact) => artifact.pageLabel ?? (artifact.pageIndex === undefined ? '-' : artifactPageNumber(artifact, 0))
    },
    {
      title: '尺寸',
      key: 'size',
      width: 160,
      render: (_, artifact) => artifact.width && artifact.height ? `${artifact.width}×${artifact.height}` : '-'
    },
    {
      title: '状态',
      key: 'flags',
      width: 180,
      render: (_, artifact) => (
        <>
          {artifact.groupable ? <Tag color="blue">可分组</Tag> : null}
          {artifact.restricted ? <Tag color="orange">受限</Tag> : null}
        </>
      )
    },
    {
      title: '安全摘要',
      dataIndex: 'safeSummary',
      width: 260,
      render: (_, artifact) => <FileParseSafeSummary value={artifact.safeSummary} />
    }
  ];

  return (
    <Card size="small" title="工件与文件">
      <ResponsiveTable
        recordLayout={{ title: 'artifactId', showTitleLabel: true, fields: ['artifactRole', 'preview', 'page', 'flags'] }}
        size="small"
        rowKey="artifactId"
        columns={columns}
        dataSource={artifacts}
        pagination={false}
        scroll={{ x: 1190 }}
      />
      {!activeArtifact ? <FileParseSourceEvidenceControls evidence={evidence} available={hasPreview} onSelect={selectHighlight} /> : null}
      <Modal
        className="file-parse-artifact-preview-modal"
        open={Boolean(activeArtifact)}
        title={'文件解析工件预览'}
        width="min(1280px, calc(100vw - 32px))"
        footer={<Button onClick={() => openArtifact()}>关闭预览</Button>}
        destroyOnHidden
        onCancel={() => openArtifact()}
      >
        {activeArtifact ? (
          <div className="file-parse-artifact-preview-layout">
            <aside ref={pageButtons} className="file-parse-artifact-preview-pages">
              {previewableArtifacts.map((artifact, index) => {
                const pageName = artifactPageName(artifact, index);
                const pageNumber = artifactPageNumber(artifact, index);
                return (
                  <Tooltip title={pageName} key={artifact.artifactId}>
                    <Button
                      htmlType="button"
                      className={
                        index === activeIndex
                          ? 'file-parse-artifact-preview-page active'
                          : 'file-parse-artifact-preview-page'
                      }
                      aria-current={index === activeIndex ? 'page' : undefined}
                      onClick={() => openArtifact(artifact.artifactId)}
                    >
                      <span className="file-parse-artifact-preview-thumb">
                        <Typography.Text type="secondary">{isPdfContent(artifact.contentType) ? 'PDF' : '图片'}</Typography.Text>
                      </span>
                      <strong>第 {pageNumber} 页</strong>
                      {artifact.pageLabel && <small>{pageName}</small>}
                    </Button>
                  </Tooltip>
                );
              })}
            </aside>
            <section className="file-parse-artifact-preview-main">
              <div className="file-parse-artifact-preview-toolbar">
                <Button size="small" disabled={activeIndex <= 0} onClick={() => movePreview(-1)}>
                  上一页
                </Button>
                <div className="file-parse-artifact-preview-current">
                  <span>第 {activeIndex + 1} / {previewableArtifacts.length} 张，页码 {artifactPageNumber(activeArtifact, activeIndex)}</span>
                  <small>{artifactPageName(activeArtifact, activeIndex)}</small>
                </div>
                <Button
                  size="small"
                  disabled={activeIndex >= previewableArtifacts.length - 1}
                  onClick={() => movePreview(1)}
                >
                  下一页
                </Button>
                <FileParseSourceEvidenceControls evidence={evidence} region={activeRegion} available={hasPreview} onSelect={selectHighlight} />
                <Button ref={reload} size="small" loading={activePreview?.loading} onClick={() => void loadPreview(activeArtifact, true)}>重新读取预览</Button>
              </div>
              <div className="file-parse-artifact-preview-stage">
                {activePreview?.loading && <span role="status"><Spin /> 正在读取预览</span>}
                {activePreview?.error && <Alert type="error" message="预览失败" action={<Button onClick={() => { reload.current?.focus(); void loadPreview(activeArtifact, true); }}>重试预览</Button>} />}
                {activePreview?.access && (highlight?.artifactId === activeArtifact.artifactId ? (
                  <FileParseSourceEvidenceImage artifact={activeArtifact} access={activePreview.access} highlight={highlight} />
                ) : <PreviewMedia
                  access={activePreview.access}
                  contentType={activePreview.access.contentType || activeArtifact.contentType}
                  label={artifactPageName(activeArtifact, activeIndex)}
                  pageNumber={artifactPageNumber(activeArtifact, activeIndex)}
                />)}
              </div>
            </section>
          </div>
        ) : null}
      </Modal>
    </Card>
  );
}

function ArtifactPreviewButton({
  artifact,
  index,
  state,
  onOpen
}: {
  artifact: FileParseArtifact;
  index?: number;
  state?: PreviewState;
  onOpen: () => void;
}) {
  if (index === undefined) {
    return <Typography.Text type="secondary">不可预览</Typography.Text>;
  }
  const label = artifactPageName(artifact, index);
  return (
    <Button
      htmlType="button"
      size="small"
      loading={state?.loading}
      aria-label={`打开 ${label} 预览`}
      onClick={onOpen}
    >
      {state?.error ? '重试预览' : '查看预览'}
    </Button>
  );
}

function PreviewMedia({
  access,
  contentType,
  label,
  pageNumber
}: {
  access: FileAccessUrl;
  contentType: string;
  label: string;
  pageNumber: number;
}) {
  if (isPdfContent(contentType)) {
    return (
      <iframe
        className="file-parse-artifact-preview-frame"
        title={label}
        src={`${access.url}#page=${pageNumber}`}
      />
    );
  }
  return (
    <img
      className="file-parse-artifact-preview-image"
      src={access.url}
      alt={label}
    />
  );
}


function artifactPageName(artifact: FileParseArtifact, index: number) {
  return artifact.pageLabel ?? `第 ${artifactPageNumber(artifact, index)} 页`;
}

function artifactPageNumber(artifact: FileParseArtifact, index: number) {
  return (artifact.pageIndex ?? index) + 1;
}

function isPreviewableContent(contentType: string) {
  return isImageContent(contentType) || isPdfContent(contentType);
}

function isImageContent(contentType: string) {
  return contentType.toLowerCase().startsWith('image/');
}

function isPdfContent(contentType: string) {
  return contentType.toLowerCase() === 'application/pdf';
}
