import { Alert, Button, Space, Spin } from 'antd';
import { Component, Suspense, createElement, lazy, useState } from 'react';
import type { Attributes, ComponentType, PropsWithRef, ReactNode } from 'react';

class PageLoadBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() {
    if (this.state.failed) return <Alert type="error" showIcon message="页面加载失败" description="请检查网络后重新加载，或返回首页。" action={<Space wrap>
      <Button onClick={() => window.location.reload()}>重新加载页面</Button>
      <a href="/">返回首页</a>
    </Space>} />;
    return this.props.children;
  }
}

type PageModule<P> = { default: (props: P) => ReactNode };

/** Call at module scope. Navigation and optional preloading share the same import. */
export function lazyPage<P extends object = object>(
  load: () => Promise<PageModule<P>>,
  loadingMessage = '正在加载页面…'
): ComponentType<P> & { preload: () => void } {
  let pending: Promise<PageModule<P>> | undefined;
  let loadedPage: PageModule<P>['default'] | undefined;
  function loadPage() {
    pending ??= load().then(module => {
      loadedPage = module.default;
      return module;
    }, error => {
      // Vite remembers attempted stylesheet loads until reload. Retrying could render without its CSS.
      if (!(error instanceof Error && error.message.startsWith('Unable to preload CSS for '))) {
        pending = undefined;
      }
      throw error;
    });
    return pending;
  }

  const Lazy = lazy(loadPage);
  function LazyPage(props: P) {
    // Keep the chosen component identity for this mount, even if the import finishes later.
    const [PreloadedPage] = useState(() => loadedPage);
    return <PageLoadBoundary><Suspense fallback={<div role="status" aria-live="polite"><Spin /> {loadingMessage}</div>}>
      {PreloadedPage ? createElement(PreloadedPage, props) : createElement(Lazy, props as Attributes & PropsWithRef<P>)}
    </Suspense></PageLoadBoundary>;
  }

  return Object.assign(LazyPage, {
    preload: () => { void loadPage().catch(() => undefined); }
  });
}
