import { usePublicRoute } from '../../../shared/hooks/usePublicRoute';
import { ConsolePageHeader } from '../../../shared/design/ConsolePageHeader';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Input, Modal, Space, Spin, Typography } from 'antd';

import { DashboardFilters } from './DashboardFilters';
import {
  buildDashboardRendererSlots,
  dashboardRendererOptions,
  resolveDashboardRenderer
} from './dashboardRenderers';
import { createDashboardShareLink } from '../../../shared/api/biApi';
import type { DashboardViewerApi } from './useDashboardViewer';
import { useDashboardViewer } from './useDashboardViewer';
import { useFeedback } from '../../../shared/design/useFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import './dashboardViewer.css';

type DashboardViewerProps = {
  dashboardCode: string;
  api?: DashboardViewerApi;
  enableShare?: boolean;
  /** Trusted host session/App/tenant/principal identity. Omit to disable persistent share reuse. */
  shareCacheScope?: string;
};

type DashboardShareCacheDefinition = {
  dashboardCode: string;
  dashboardVersionId: string;
  revisionNo: number;
};

type DashboardShareCacheEntry = {
  url: string;
  createdAt: number;
};

const DASHBOARD_SHARE_CACHE_PREFIX = 'saasforge.bi.dashboardShare.';
const DASHBOARD_SHARE_CACHE_TTL_MS = 10 * 60 * 1000;

export function DashboardViewer({
  dashboardCode, api, enableShare = false, shareCacheScope
}: DashboardViewerProps) {
  const shareBasePath = usePublicRoute('/share/bi/dashboard/');
  const cacheScope = shareCacheScope && shareBasePath !== window.location.origin + '/share/bi/dashboard/'
    ? JSON.stringify([shareCacheScope, shareBasePath]) : shareCacheScope;
  const { message } = useFeedback();
  const state = useDashboardViewer(dashboardCode, api);
  const requests = useRequestEpoch();
  const owner = JSON.stringify([cacheScope, dashboardCode, state.definition?.dashboardVersionId, state.definition?.revisionNo, enableShare]);
  const currentOwner = useRef(owner);
  currentOwner.current = owner;
  const [shareOwner, setShareOwner] = useState<string>();
  const [sharing, setSharing] = useState(false);
  const [shareUrl, setShareUrl] = useState<string>();
  const [shareWarning, setShareWarning] = useState<string>();
  const [shareError, setShareError] = useState<string>();
  useEffect(() => {
    requests.invalidate('share');
    requests.invalidate('copy');
    setSharing(false); setShareUrl(undefined); setShareWarning(undefined); setShareError(undefined);
  }, [owner, requests]);

  if (state.loading) {
    return <><ConsolePageHeader title="数据驾驶舱" /><div role="status"><Spin /> 正在加载看板…</div></>;
  }

  if (state.error || !state.definition) {
    return (
      <>
        <ConsolePageHeader title="数据驾驶舱" />
        <Alert
          type="error"
          showIcon
          message={state.error ?? '看板加载失败'}
          action={<Button aria-label="重试" onClick={() => state.refresh({ forceRefresh: true })}>重试</Button>}
        />
      </>
    );
  }

  const { definition } = state;
  const Renderer = resolveDashboardRenderer(definition);
  const rendererConfig = definition.renderer.rendererConfig;
  const sharingCurrent = shareOwner === owner && sharing;

  const shareDashboard = async () => {
    const valid = requests.begin('share');
    const isCurrent = () => valid() && currentOwner.current === owner;
    setShareOwner(owner);
    setSharing(true);
    setShareError(undefined);
    setShareUrl(undefined);
    setShareWarning(undefined);
    try {
      const cachedUrl = readCachedDashboardShareUrl(definition, cacheScope);
      if (cachedUrl) {
        setShareUrl(cachedUrl);
        const copied = await copyShareUrl(cachedUrl);
        if (!isCurrent()) return;
        if (copied) message.success('已复用最近生成的分享链接，并复制到剪贴板。');
        else setShareWarning('当前浏览器未允许自动复制，请手动选中链接复制。');
        return;
      }
      const link = await createDashboardShareLink(definition.dashboardCode, {
        expectedRevision: definition.revisionNo
      });
      if (!isCurrent()) return;
      const url = shareBasePath + encodeURIComponent(link.shareToken);
      writeCachedDashboardShareUrl(definition, url, cacheScope);
      setShareUrl(url);
      const copied = await copyShareUrl(url);
      if (!isCurrent()) return;
      if (copied) message.success('链接已自动复制，你也可以复制或直接打开独立预览页面。');
      else setShareWarning('当前浏览器未允许自动复制，请手动选中链接复制。');
    } catch (error) {
      if (isCurrent()) setShareError(error instanceof Error ? error.message : '创建分享链接失败');
    } finally {
      if (isCurrent()) setSharing(false);
    }
  };

  function closeShare() {
    requests.invalidate('share');
    requests.invalidate('copy');
    setSharing(false);
    setShareUrl(undefined);
  }

  async function copyExistingShareUrl(url: string) {
    const isCurrent = requests.begin('copy');
    const copied = await copyShareUrl(url);
    if (!isCurrent() || currentOwner.current !== owner) return;
    if (copied) {
      setShareWarning(undefined);
      message.success('链接已复制');
    } else {
      setShareWarning('当前浏览器未允许自动复制，请手动选中链接复制。');
    }
  }

  return (
    <section className="bi-dashboard-viewer">
      <header className="bi-dashboard-viewer-header">
        <Space direction="vertical" size={2}>
          <Typography.Title level={1} className="bi-dashboard-viewer-title">{definition.title}</Typography.Title>
          <Typography.Text type="secondary">
            {definition.dashboardName} · Revision {definition.revisionNo}
          </Typography.Text>
        </Space>
        <div className="bi-dashboard-viewer-actions bi-print-hidden">
          {state.lastCompletedAt && (
            <Typography.Text className="bi-dashboard-refresh-time bi-print-hidden" type="secondary">
              刷新于 {formatDateTime(state.lastCompletedAt)}
            </Typography.Text>
          )}
          <Space wrap>
            <Button
              aria-label="刷新"
              aria-busy={state.querying}
              disabled={state.querying}
              loading={state.querying}
              onClick={() => state.refresh({ forceRefresh: true })}
            >
              刷新
            </Button>
            <Button aria-label="打印 / 保存 PDF" onClick={printDashboard}>
              打印 / 保存 PDF
            </Button>
            {enableShare && (
              <Button aria-label="分享预览" aria-busy={sharingCurrent} loading={sharingCurrent} onClick={shareDashboard}>
                分享预览
              </Button>
            )}
          </Space>
        </div>
      </header>

      <Modal
        className="bi-dashboard-share-modal bi-print-hidden"
        title="分享预览链接"
        open={shareOwner === owner && Boolean(shareUrl)}
        onCancel={closeShare}
        footer={shareOwner === owner && shareUrl ? [
          <Button key="close" onClick={closeShare}>
            关闭
          </Button>,
          <Button key="copy" onClick={() => void copyExistingShareUrl(shareUrl)}>
            复制链接
          </Button>,
          <Button key="open" type="primary" onClick={() => openShareUrl(shareUrl)}>
            打开预览
          </Button>
        ] : null}
      >
        <Space className="bi-dashboard-share-dialog-content" direction="vertical" size="middle">
          <label className="bi-dashboard-share-url-label" htmlFor="bi-dashboard-share-url">
            分享链接
          </label>
          <Input id="bi-dashboard-share-url" readOnly value={shareOwner === owner ? shareUrl ?? '' : ''} />
          {shareWarning && <Alert type="warning" showIcon message={shareWarning} />}
        </Space>
      </Modal>
      {shareOwner === owner && shareError && (
        <Alert
          className="bi-dashboard-share-alert bi-print-hidden"
          type="error"
          showIcon
          message={shareError}
        />
      )}
      {state.queryError && <Alert className="bi-print-hidden" type="error" showIcon message={state.queryError} />}
      <DashboardFilters filters={definition.filters} values={state.filters} onChange={state.setFilterValue} />

      <Renderer
        definition={definition}
        rendererConfig={rendererConfig}
        rendererOptions={dashboardRendererOptions(rendererConfig)}
        slotsByKey={buildDashboardRendererSlots(definition, state.widgetsByKey)}
        widgetsByKey={state.widgetsByKey}
        onRetryWidget={state.retryWidget}
        onDataClick={state.applyWidgetClick}
      />
    </section>
  );
}

function printDashboard() {
  const printClassName = 'bi-dashboard-printing';
  const cleanup = () => document.body.classList.remove(printClassName);
  document.body.classList.add(printClassName);
  window.addEventListener('afterprint', cleanup, { once: true });
  window.print();
  window.setTimeout(cleanup, 1000);
}


function dashboardShareCacheKey(definition: DashboardShareCacheDefinition, scope: string) {
  return `${DASHBOARD_SHARE_CACHE_PREFIX}${encodeURIComponent(scope)}:${encodeURIComponent(definition.dashboardCode)}:${encodeURIComponent(definition.dashboardVersionId)}:${definition.revisionNo}`;
}

function readCachedDashboardShareUrl(definition: DashboardShareCacheDefinition, scope?: string): string | undefined {
  if (!scope) return undefined;
  const key = dashboardShareCacheKey(definition, scope);
  try {
    const raw = window.sessionStorage.getItem(key);
    if (!raw) {
      return undefined;
    }
    const entry = JSON.parse(raw) as Partial<DashboardShareCacheEntry>;
    const now = Date.now();
    if (typeof entry.url === 'string'
        && entry.url.length > 0
        && typeof entry.createdAt === 'number'
        && entry.createdAt <= now
        && now - entry.createdAt <= DASHBOARD_SHARE_CACHE_TTL_MS) {
      return entry.url;
    }
    window.sessionStorage.removeItem(key);
  } catch {
    window.sessionStorage.removeItem(key);
  }
  return undefined;
}

function writeCachedDashboardShareUrl(definition: DashboardShareCacheDefinition, url: string, scope?: string) {
  if (!scope) return;
  try {
    window.sessionStorage.setItem(dashboardShareCacheKey(definition, scope), JSON.stringify({
      url,
      createdAt: Date.now()
    } satisfies DashboardShareCacheEntry));
  } catch {
    // Sharing still works if browser storage is unavailable.
  }
}

function openShareUrl(url: string) {
  window.open(url, '_blank', 'noopener,noreferrer');
}

async function copyShareUrl(url: string): Promise<boolean> {
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(url);
      return true;
    } catch {
      return false;
    }
  }
  return false;
}
