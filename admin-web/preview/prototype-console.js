import { registerPages } from './prototype-console-pages.js';
import { createWorkspaces } from './workspaces.tsx';

import { createLists, escapeText } from './prototype-lists.ts';

const lists = createLists();
let workspaces;

const app = document.querySelector('#app');
const state = {
  phase: 'login',
  area: 'business',
  loginPending: false,
  loginError: '',
  tenantModal: false,
  passwordModal: false,
  passwordError: '',
  passwordData: {},
  tenant: '演示租户',
  selectedPath: '/dashboard',
  selectedLabel: '数据驾驶舱',
  userMenu: false,
  contextOpen: false,
  menuOpen: false,
  navExpanded: false,
  searchOpen: false,
  activeTab: '',
  drawer: '',
  formOpen: false,
  formMode: 'create',
  confirmAction: '',
  confirmActionKey: '',
  rawApiKey: '',
  selectedItem: '',
  workflowName: '',
  pageNotice: '',
  imDraft: '',
  imConversationPage: 1,
  formData: {},
  formError: '',
  selection: undefined,
  rowStatusOverrides: {},
  moreConversations: false,
  moreRuns: false,
  delegatedClick: false,
  menus: null,
  routes: null,
  history: []
};
const logo = '/brand/saasforge-mark.svg';
const area = () => state.menus.areas.find((item) => item.key === state.area);
const entry = () =>
  state.routes.entries.find((item) => item.previewPath === state.selectedPath) ??
  state.routes.entries.find((item) => `/${item.routePattern}` === state.selectedPath);
const setHash = (path) => workspaces.navigate(path.replace(/^#/, ''));
function loginSubmit(event) {
  event.preventDefault();
  const data = new FormData(event.currentTarget);
  if (!String(data.get('account') || '').trim() || !String(data.get('password') || '')) {
    state.loginError = '请输入账号和密码';
    render();
    return;
  }
  state.loginPending = true;
  state.loginError = '';
  render();
  setTimeout(() => {
    state.loginPending = false;
    state.tenantModal = true;
    render();
  }, 500);
}
function enterTenant() {
  state.tenantModal = false;
  state.phase = 'console';
  state.area = 'business';
  workspaces = createWorkspaces(
    state.tenant,
    (path) => {
      syncRoute(path);
      render();
    },
    logout
  );
  workspaces.navigate('/dashboard', true);
}
function logout() {
  workspaces.close();
  lists.clear();
  state.rowStatusOverrides = {};
  workspaces = undefined;
  state.phase = 'login';
  state.userMenu = false;
  state.contextOpen = false;
  state.menuOpen = false;
  state.searchOpen = false;
  state.passwordModal = false;
  state.passwordError = '';
  state.passwordData = {};
  state.rawApiKey = '';
  state.selectedPath = '/dashboard';
  state.selectedLabel = '数据驾驶舱';
  window.history.replaceState({}, '', window.location.pathname);
  render();
}
function selectMenu(path, label) {
  state.userMenu = false;
  state.contextOpen = false;
  state.menuOpen = false;
  state.searchOpen = false;
  state.passwordModal = false;
  state.passwordError = '';
  state.passwordData = {};
  state.rawApiKey = '';
  state.drawer = '';
  state.formOpen = false;
  state.formMode = 'create';
  state.confirmAction = '';
  state.confirmActionKey = '';
  state.workflowName = '';
  state.selectedItem = '';
  state.imDraft = '';
  state.imConversationPage = 1;
  state.pageNotice = '';
  state.formData = {};
  state.formError = '';
  state.moreConversations = false;
  state.moreRuns = false;
  state.activeTab = '';
  state.history = state.history.filter((item) => item !== path);
  state.history.push(state.selectedPath);
  state.selectedLabel = label || state.selectedLabel;
  setHash(path);
}
function switchArea(areaKey) {
  state.area = areaKey;
  state.selectedPath = areaKey === 'business' ? '/dashboard' : '/platform/reports';
  state.selectedLabel = areaKey === 'business' ? '数据驾驶舱' : '报表';
  state.userMenu = false;
  state.contextOpen = false;
  setHash(state.selectedPath);
}
function menuLabelForPath(path) {
  const menus = state.menus?.areas?.flatMap((area) => area.menus || []) || [];
  const exact = menus.find((item) => item.path === path);
  if (exact) return exact.label;
  const dynamic = menus
    .filter((item) => path.startsWith(`${item.path}/`))
    .sort((left, right) => right.path.length - left.path.length)[0];
  return dynamic?.label;
}
function syncRoute(path) {
  state.selection = undefined;
  const pathname = path.split('?')[0];
  const query = new URLSearchParams(path.split('?')[1] || '');
  const item =
    state.routes?.entries.find((entry) => entry.previewPath === pathname) ||
    state.routes?.entries.find((entry) => `/${entry.routePattern}` === pathname);
  state.selectedPath = path;
  state.selectedLabel = menuLabelForPath(pathname) || item?.title || state.selectedLabel;
  if (pathname.startsWith('/platform/')) state.area = 'platform';
  else if (
    pathname === '/dashboard' ||
    pathname.startsWith('/dashboard/') ||
    pathname === '/rbac' ||
    pathname.startsWith('/account/')
  )
    state.area = 'business';
  state.activeTab = query.get('tab') || '';
  state.drawer = '';
  state.passwordModal = false;
  state.passwordError = '';
  state.passwordData = {};
  state.rawApiKey = '';
  state.formOpen = false;
  state.formMode = 'create';
  state.confirmAction = '';
  state.confirmActionKey = '';
  state.workflowName = '';
  state.selectedItem = '';
  state.imDraft = '';
  state.imConversationPage = 1;
  state.formData = {};
  state.formError = '';
  state.moreConversations = false;
  state.moreRuns = false;
  state.pageNotice = '';
}
function toggleWorkspace() {
  state.contextOpen = !state.contextOpen;
  state.userMenu = false;
  render();
}
function renderLogin() {
  app.innerHTML = `<main class="login-page" aria-label="管理后台登录原型"><header class="login-page__header"><div class="login-page__brand"><img src="${logo}" alt="" /><strong>SaaSForge</strong></div></header><div class="login-page__content"><section class="login-page__story"><div class="eyebrow">PLATFORM CONSOLE</div><p class="tagline">让能力有序协作，<br />让工作清晰展开。</p><p class="description">一个入口，连接资源配置、流程运行与团队协作。轻量界面，专注每一次操作。</p><div class="points"><span>♢ 可信范围</span><span>▦ 能力协作</span><span>◎ 运行可见</span></div><div class="login-page__decoration" aria-hidden="true"><i style="height:48px;opacity:.2"></i><i style="height:78px;opacity:.4"></i><i style="height:108px;opacity:.6"></i><i style="height:142px;opacity:.8"></i><i style="height:178px"></i></div></section><section class="login-card"><h1>欢迎回来</h1><p class="subtitle">登录你的平台工作空间</p>${state.loginError ? `<div class="alert" role="alert">${state.loginError}</div>` : ''}<form id="login-form"><div class="form-item"><label for="account">账号</label><input id="account" name="account" placeholder="请输入账号" autocomplete="username" ${state.loginPending ? 'disabled' : ''} /></div><div class="form-item"><label for="password">密码</label><input id="password" name="password" type="password" placeholder="请输入密码" autocomplete="current-password" ${state.loginPending ? 'disabled' : ''} /></div><p style="color:var(--muted);font-size:13px">请使用已授权的账号登录</p><button class="button primary block" type="submit" ${state.loginPending ? 'disabled' : ''}>${state.loginPending ? '登录中…' : '登录'} <span aria-hidden>→</span></button></form><p class="login-note">仅进入当前账号已授权的工作空间</p></section></div><footer class="login-page__footer">SaaSForge · 平台工作空间</footer>${state.tenantModal ? `<div class="modal-mask"><section class="modal" role="dialog" aria-modal="true" aria-labelledby="tenant-title"><h2 id="tenant-title">选择本次登录租户</h2><p>仅本次会话生效，不记住默认租户。</p><div class="tenant-option" data-selected="true"><span><strong>演示租户</strong><span>demo-tenant</span></span><span>✓</span></div><div class="modal__actions"><button class="button" data-action="return-login">返回登录</button><button class="button primary" data-action="enter-tenant">进入租户 · 演示租户</button></div></section></div>` : ''}</main>`;
  document.querySelector('#login-form').addEventListener('submit', loginSubmit);
  document
    .querySelectorAll('[data-action="enter-tenant"]')
    .forEach((button) => button.addEventListener('click', enterTenant));
  document.querySelectorAll('[data-action="return-login"]').forEach((button) =>
    button.addEventListener('click', () => {
      state.tenantModal = false;
      state.loginPending = false;
      render();
    })
  );
}
function groupedMenus() {
  const groups = new Map();
  area().menus.forEach((item) => groups.set(item.group, [...(groups.get(item.group) || []), item]));
  return [...groups.entries()];
}
function activeMenuPath() {
  const pathname = state.selectedPath.split('?')[0];
  return (
    state.menus?.areas
      ?.flatMap((area) => area.menus || [])
      .map((item) => item.path)
      .filter((path) => pathname === path || pathname.startsWith(`${path}/`))
      .sort((a, b) => b.length - a.length)[0] || pathname
  );
}
function renderMenu() {
  return groupedMenus()
    .map(
      ([group, items]) =>
        `<section class="menu-group"><div class="menu-group__title">${group}</div>${items.map((item) => `<button class="menu-item" type="button" data-path="${item.path}" data-label="${item.label}" data-active="${activeMenuPath() === item.path}" title="${item.label}"><span class="menu-item__icon" aria-hidden="true">${item.label.slice(0, 1)}</span><span class="menu-item__label">${item.label}</span>${item.children?.length ? '<span class="menu-item__arrow">›</span>' : ''}</button>${item.children?.length ? `<div class="menu-children">${item.children.map((child) => `<button class="menu-child" type="button" data-path="${child.path}" data-label="${child.label}" data-active="${child.path === state.selectedPath && child.label === state.selectedLabel}">${child.label}</button>`).join('')}</div>` : ''}`).join('')}</section>`
    )
    .join('');
}
const { pageContent, formModal } = registerPages({ state, entry, detailDrawer });
function searchItems() {
  const query = String(state.searchQuery || '')
    .trim()
    .toLowerCase();
  const menus = (state.menus?.areas || [])
    .flatMap((item) => item.menus || [])
    .flatMap((item) => [item, ...(item.children || [])]);
  const menuPaths = new Set(menus.map((item) => item.path));
  const routeItems = (state.routes?.entries || [])
    .filter((item) => item.previewPath && !menuPaths.has(item.previewPath))
    .map((item) => ({
      path: item.previewPath,
      label: item.title,
      description: `${item.group || '生产页面'} · ${item.kind || 'page'}`
    }));
  const items = [...menus, ...routeItems];
  return items
    .filter((item) => !query || `${item.label} ${item.path} ${item.description || ''}`.toLowerCase().includes(query))
    .slice(0, 12);
}
function renderSearchOverlay() {
  if (!state.searchOpen) return '';
  const items = searchItems();
  return `<div class="modal-mask command-mask" data-action="close-search"><section class="modal command-dialog" role="dialog" aria-modal="true" aria-labelledby="search-title" onclick="event.stopPropagation()"><div class="command-head"><div><h2 id="search-title">搜索与跳转</h2><p>按页面名称或路由查找入口</p></div><button class="button" data-action="close-search">关闭</button></div><input class="command-input" id="prototype-search" type="search" placeholder="搜索页面，例如：工作流、报表、权限" value="${escapeText(state.searchQuery)}" />${items.length ? `<div class="command-results">${items.map((item) => `<button type="button" class="command-result" data-path="${item.path}" data-label="${item.label}"><span><strong>${item.label}</strong><small>${item.description || ''}</small></span><code>${item.path}</code></button>`).join('')}</div>` : '<div class="empty-state">没有匹配的页面</div>'}</section></div>`;
}
function openSearch() {
  state.searchOpen = true;
  state.searchQuery = '';
  render();
  setTimeout(() => document.querySelector('#prototype-search')?.focus(), 0);
}
function closeSearch() {
  state.searchOpen = false;
  state.searchQuery = '';
  render();
}
function renderTenantSwitch() {
  if (!state.tenantModal) return '';
  return `<div class="modal-mask" data-action="close-tenant"><section class="modal" role="dialog" aria-modal="true" aria-labelledby="tenant-switch-title" onclick="event.stopPropagation()"><h2 id="tenant-switch-title">切换当前租户</h2><p>切换后，列表、权限和数据范围都会使用新的租户上下文。</p><div class="tenant-option" data-selected="true"><span><strong>演示租户</strong><span>demo-tenant · 当前账号已授权</span></span><span>✓</span></div><div class="modal__actions"><button class="button" data-action="close-tenant">取消</button><button class="button primary" data-action="confirm-tenant">进入演示租户</button></div></section></div>`;
}
function renderConfirmModal() {
  if (!state.confirmAction) return '';
  return `<div class="modal-mask"><section class="modal" role="dialog" aria-modal="true" aria-labelledby="confirm-title"><h2 id="confirm-title">确认操作</h2><p>确定要执行“${state.confirmAction}”吗？确认后当前页面会更新操作状态。</p><div class="modal__actions"><button class="button" data-action="cancel-confirm">继续查看</button><button class="button danger" data-action="accept-confirm">确认${state.confirmAction}</button></div></section></div>`;
}
function renderPasswordModal() {
  if (!state.passwordModal) return '';
  return `<div class="modal-mask"><section class="modal password-modal" role="dialog" aria-modal="true" aria-labelledby="password-title"><h2 id="password-title">修改密码</h2><p>修改后需要使用新密码登录当前账号。</p>${state.passwordError ? `<div class="alert" role="alert">${state.passwordError}</div>` : ''}<div class="form-grid"><div class="field field-wide"><label for="current-password">当前密码</label><input id="current-password" type="password" data-password-field="current" autocomplete="current-password" /></div><div class="field field-wide"><label for="new-password">新密码</label><input id="new-password" type="password" data-password-field="next" autocomplete="new-password" /></div><div class="field field-wide"><label for="confirm-password">确认新密码</label><input id="confirm-password" type="password" data-password-field="confirm" autocomplete="new-password" /></div></div><div class="modal__actions"><button class="button" data-action="close-password">取消</button><button class="button primary" data-action="save-password">保存</button></div></section></div>`;
}
function renderRawApiKey() {
  if (!state.rawApiKey) return '';
  return `<div class="modal-mask"><section class="modal" role="dialog" aria-modal="true" aria-labelledby="raw-api-key-title"><h2 id="raw-api-key-title">保存 API Key</h2><div class="alert warn">明文只显示一次，关闭后无法再次查看。</div><div class="form-grid"><div class="field field-wide"><label for="raw-api-key-value">API Key 明文</label><div class="inline-control"><input id="raw-api-key-value" aria-label="API Key 明文" readonly value="${state.rawApiKey}" /><button class="button" data-action="copy-api-key">复制</button></div></div></div><div class="modal__actions"><button class="button primary" data-action="close-api-key">我已保存</button></div></section></div>`;
}

function renderWorkspacePopover() {
  if (!state.contextOpen) return '';
  const current = state.area;
  return `<div class="workspace-dropdown" role="menu" aria-label="切换工作区"><div class="workspace-dropdown__title">工作区</div><button role="menuitem" data-action="${current === 'business' ? 'platform' : 'business'}"><span class="workspace-dropdown__mark">${current === 'business' ? 'P' : 'B'}</span><span><strong>${current === 'business' ? '平台配置' : '业务后台'}</strong><small>${current === 'business' ? '资源、流程与运行配置' : '业务数据与日常工作'}</small></span><span>↗</span></button><div class="workspace-dropdown__current">当前工作区：${configLabel()}</div></div>`;
}
function configLabel() {
  return area()?.label || '业务后台';
}
function detailDrawer() {
  if (!state.drawer) return '';
  const fields = state.selection?.fields ?? [];
  const summary = fields
    .map(([label, value]) => `<div><span>${escapeText(label)}</span><strong>${escapeText(value || '—')}</strong></div>`)
    .join('');
  return `<div class="drawer-mask" data-page-drawer="true" data-action="close-drawer">
    <aside class="drawer-panel" role="dialog" aria-modal="true" aria-labelledby="record-title">
      <div class="drawer-header"><h3 id="record-title">${escapeText(state.drawer)}</h3>
        <button type="button" class="button" data-action="close-drawer">关闭</button>
      </div>
      <div class="detail-list">${summary}</div>
    </aside>
  </div>`;
}
function renderConsole() {
  if (state.selectedPath.startsWith('/share/')) {
    app.replaceChildren(workspaces.host);
    return;
  }
  const previousScroll = app.querySelector('.admin-layout__menu-scroll')?.scrollTop || 0;
  const config = area();
  const mobileNavigationOpen = window.matchMedia('(max-width: 767px)').matches && state.menuOpen;
  const navExpanded = mobileNavigationOpen || state.navExpanded;
  const embedded = workspaces.handles(state.selectedPath);
  const content = embedded ? '' : pageContent();
  const genericDrawer = state.drawer && !content.includes('data-page-drawer') ? detailDrawer() : '';
  app.innerHTML = `<main class="admin-layout" data-area="${state.area}" data-nav-expanded="${navExpanded}" aria-label="${config.label} 原型"><aside class="admin-layout__sider" data-open="${state.menuOpen}"><div class="admin-layout__brand"><img src="${logo}" alt="" /><div><div class="admin-layout__brand-name">SaaSForge</div><div class="admin-layout__brand-subtitle">${config.subtitle}</div></div></div><div class="sidebar-search"><button type="button" data-action="open-search" aria-label="搜索页面"><span aria-hidden>⌕</span><span class="sidebar-search__label">搜索页面</span><kbd>⌘ K</kbd></button></div><div class="admin-layout__menu-scroll">${renderMenu()}</div></aside>${state.menuOpen ? '<div class="nav-mask" data-action="toggle-menu" aria-hidden="true"></div>' : ''}<section class="admin-layout__main"><header class="admin-layout__header"><button class="navigation-toggle" data-action="toggle-menu" aria-label="${navExpanded ? '收起导航' : '展开导航'}" aria-expanded="${navExpanded}">☰</button><div class="admin-layout__title">${state.selectedLabel}</div><div class="admin-layout__actions">${state.area === 'platform' ? `<button class="button header-home" data-path="/dashboard" data-label="数据驾驶舱">返回业务后台</button>` : ''}<button class="user-trigger" data-action="toggle-user"><span class="avatar">常</span><span class="user-trigger__label">常飞</span><span aria-hidden>⌄</span></button>${!window.matchMedia('(max-width: 767px)').matches ? `<button class="button header-logout" data-action="logout">退出</button>` : ''}${state.userMenu ? `<div class="user-dropdown"><div class="user-dropdown__identity">常飞<span>${state.tenant} · ${config.label}</span></div>${state.area === 'business' ? `<button data-path="/platform/reports" data-label="报表">平台配置</button>` : `<button data-path="/dashboard" data-label="数据驾驶舱">业务后台</button>`}<button data-action="open-context">切换租户</button><button data-action="change-password">修改密码</button><button data-path="${state.area === 'business' ? '/account/security' : '/platform/account/security'}" data-label="账号安全">账号安全</button><button class="danger" data-action="logout">退出登录</button></div>` : ''}</div></header><main class="admin-layout__content" aria-label="${state.selectedLabel}">${content}</main></section></main>${state.formOpen ? formModal() : ''}${renderSearchOverlay()}${renderTenantSwitch()}${renderConfirmModal()}${renderPasswordModal()}${renderRawApiKey()}${genericDrawer}`;
  if (embedded) app.querySelector('.admin-layout__content').append(workspaces.host);
  else lists.mount(app, state.selectedPath, state.rowStatusOverrides);
  const menu = app.querySelector('.admin-layout__menu-scroll');
  menu.scrollTop = previousScroll;
  const active = menu.querySelector('.menu-item[data-active="true"]');
  if (active) {
    const bounds = menu.getBoundingClientRect();
    const item = active.getBoundingClientRect();
    if (item.top < bounds.top) menu.scrollTop -= bounds.top - item.top;
    if (item.bottom > bounds.bottom) menu.scrollTop += item.bottom - bounds.bottom;
  }
  bindConsole();
}
function resolveMutation(label) {
  if (label.includes('停用')) return { label: '已停用', tone: 'warn' };
  if (label.includes('启用')) return { label: '已启用', tone: '' };
  if (label.includes('删除')) return { label: '已删除', tone: 'error' };
  if (label.includes('解绑')) return { label: '未绑定', tone: 'warn' };
  if (label.includes('取消')) return { label: '已取消', tone: 'warn' };
  if (label.includes('排空')) return { label: '已排空', tone: '' };
  if (label.includes('清理')) return { label: '已清理', tone: '' };
  if (label.includes('回滚')) return { label: '已回滚', tone: 'warn' };
  if (label.includes('完成')) return { label: '已完成', tone: '' };
  if (label.includes('发布')) return { label: '已发布', tone: '' };
  if (label.includes('重试')) return { label: '重试中', tone: 'warn' };
  return null;
}
function bindConsole() {
  if (!state.delegatedClick) {
    state.delegatedClick = true;
    document.addEventListener('keydown', (event) => {
      if (state.phase !== 'console' || event.defaultPrevented || event.isComposing) return;
      if (event.key.toLowerCase() === 'k' && (event.ctrlKey || event.metaKey)) {
        event.preventDefault();
        openSearch();
        return;
      }
      if (event.key !== 'Escape') return;
      const close = state.confirmAction
        ? 'cancel-confirm'
        : state.searchOpen
          ? 'close-search'
          : state.passwordModal
            ? 'close-password'
            : state.tenantModal
              ? 'close-tenant'
              : state.formOpen
                ? 'close-form'
                : state.drawer
                  ? 'close-drawer'
                  : state.rawApiKey
                    ? 'close-api-key'
                    : '';
      if (close) {
        event.preventDefault();
        app.querySelector(`button[data-action="${close}"]`)?.click();
      } else if (state.userMenu || state.menuOpen || state.contextOpen) {
        state.userMenu = state.menuOpen = state.contextOpen = false;
        render();
      }
    });
    document.addEventListener('click', (event) => {
      const mask = event.target;
      if (mask instanceof Element && mask.matches('.drawer-mask[data-action], .modal-mask[data-action]')) {
        mask.querySelector(`button[data-action="${mask.dataset.action}"]`)?.click();
      }
    });
    document.addEventListener(
      'click',
      (event) => {
        const button = event.target.closest('button,[data-path]');
        if (state.phase !== 'console' || !button || !app.contains(button) || button.closest('.prototype-workspace'))
          return;
        if (button.closest('.filter-bar, .table-pagination') && button.onclick) return;
        const action = button.dataset.action;
        if (!action && !button.dataset.path) return;
        event.stopPropagation();
        const record = lists.selected(button);
        if (record) state.selection = record;
        else if (!button.closest('.drawer-panel, .modal, .modal-mask, .drawer-mask')) state.selection = undefined;
        if (action === 'path' || (!action && button.dataset.path)) {
          selectMenu(button.dataset.path, button.dataset.label);
          return;
        }
        if (action === 'toggle-menu') {
          if (window.matchMedia('(max-width: 767px)').matches) state.menuOpen = !state.menuOpen;
          else if (window.matchMedia('(max-width: 1023px)').matches) state.navExpanded = !state.navExpanded;
          else state.menuOpen = !state.menuOpen;
          render();
          return;
        }
        if (action === 'toggle-user') {
          state.userMenu = !state.userMenu;
          state.contextOpen = false;
          render();
          return;
        }
        if (action === 'toggle-workspace') {
          toggleWorkspace();
          return;
        }
        if (action === 'open-search') {
          openSearch();
          return;
        }
        if (action === 'close-search') {
          closeSearch();
          return;
        }
        if (action === 'im-new-conversation') {
          state.drawer = 'im-create';
          render();
          return;
        }
        if (action === 'im-close-conversation') {
          state.selectedItem = '';
          state.imDraft = '';
          render();
          return;
        }
        if (action === 'im-load-more') {
          state.imConversationPage += 1;
          state.pageNotice = '已加载更多会话';
          render();
          return;
        }
        if (action === 'im-send') {
          const draft = String(state.imDraft || '').trim();
          if (!draft) {
            state.pageNotice = '请输入消息';
            render();
            return;
          }
          state.imDraft = '';
          state.pageNotice = '消息已发送';
          render();
          return;
        }
        if (action === 'im-create') {
          state.drawer = '';
          state.selectedItem = '会话 · 1003';
          state.pageNotice = '会话已创建';
          render();
          return;
        }
        if (action === 'load-conversations' || action === 'load-runs') {
          if (action === 'load-conversations') state.moreConversations = true;
          else state.moreRuns = true;
          render();
          return;
        }
        if (action === 'open-context') {
          state.contextOpen = false;
          state.tenantModal = true;
          render();
          return;
        }
        if (action === 'change-password') {
          state.userMenu = false;
          state.passwordError = '';
          state.passwordData = {};
          state.passwordModal = true;
          render();
          return;
        }
        if (action === 'close-password') {
          state.passwordModal = false;
          state.passwordError = '';
          state.passwordData = {};
          render();
          return;
        }
        if (action === 'close-api-key') {
          state.rawApiKey = '';
          state.pageNotice = 'API Key 已保存';
          render();
          return;
        }
        if (action === 'copy-api-key') {
          state.pageNotice = 'API Key 已复制';
          render();
          return;
        }
        if (action === 'save-password') {
          const current = String(state.passwordData.current || '');
          const next = String(state.passwordData.next || '');
          const confirm = String(state.passwordData.confirm || '');
          if (!current || !next || !confirm) {
            state.passwordError = '请填写完整的密码信息';
            render();
            return;
          }
          if (next.length < 8) {
            state.passwordError = '新密码至少需要 8 个字符';
            render();
            return;
          }
          if (next !== confirm) {
            state.passwordError = '两次输入的新密码不一致';
            render();
            return;
          }
          state.passwordModal = false;
          state.passwordError = '';
          state.passwordData = {};
          state.pageNotice = '密码已修改';
          render();
          return;
        }
        if (action === 'close-tenant') {
          state.tenantModal = false;
          render();
          return;
        }
        if (action === 'confirm-tenant') {
          state.tenantModal = false;
          state.pageNotice = '已切换到演示租户';
          render();
          return;
        }
        if (action === 'logout') {
          setHash('/login');
          return;
        }
        if (action === 'platform') {
          switchArea('platform');
          return;
        }
        if (action === 'business') {
          switchArea('business');
          return;
        }
        if (action === 'tab') {
          state.activeTab = button.dataset.tab || '';
          if (state.selectedPath.split('?')[0] === '/platform/credentials') {
            setHash(`/platform/credentials?tab=${encodeURIComponent(state.activeTab)}`);
            return;
          }
          render();
          return;
        }
        if (action === 'confirm') {
          state.drawer = '';
          state.confirmAction = button.dataset.actionLabel || button.textContent.trim();
          state.confirmActionKey = button.dataset.statusKey || state.selection?.key || '';
          render();
          return;
        }
        if (action === 'cancel-confirm') {
          state.confirmAction = '';
          state.confirmActionKey = '';
          render();
          return;
        }
        if (action === 'accept-confirm') {
          const actionLabel = state.confirmAction;
          const actionKey = state.confirmActionKey;
          state.confirmAction = '';
          state.confirmActionKey = '';
          const result = resolveMutation(actionLabel);
          if (result && actionKey) state.rowStatusOverrides[actionKey] = result;
          state.pageNotice = '已完成：' + actionLabel;

          render();
          return;
        }
        if (action === 'publish') {
          state.confirmActionKey = state.selection?.key || '';
          state.confirmAction = button.dataset.actionLabel || button.textContent.trim();
          render();
          return;
        }
        if (action === 'workflow-panel') {
          state.drawer = button.dataset.panel || 'issues';
          render();
          return;
        }
        if (action === 'workflow-node') {
          state.selectedItem = button.dataset.item || button.textContent.trim();
          state.drawer = 'node';
          render();
          return;
        }
        if (action === 'workflow-add-end') {
          state.selectedItem = '结束';
          state.pageNotice = '已添加结束节点';
          render();
          return;
        }
        if (action === 'select-item') {
          state.selectedItem = button.dataset.item || button.textContent.trim();
          state.pageNotice = '已选择：' + state.selectedItem;
          render();
          return;
        }
        if (action === 'form') {
          state.formMode = button.dataset.formMode || 'create';
          state.formOpen = true;
          render();
          return;
        }
        if (action === 'import') {
          state.formMode = 'import';
          state.formOpen = true;
          render();
          return;
        }
        if (action === 'close-form') {
          state.formOpen = false;
          state.formMode = 'create';
          state.formData = {};
          render();
          return;
        }
        if (action === 'drawer') {
          state.drawer = button.dataset.actionLabel || button.textContent.trim() || '详情';
          render();
          return;
        }
        if (action === 'close-drawer') {
          state.drawer = '';
          render();
          return;
        }
        if (action === 'insert-email-variable') {
          const field = button.dataset.emailField || '';
          const variable = button.dataset.emailVariable || '';
          state.formData[field] = `${state.formData[field] || ''}{{${variable}}}`;
          state.pageNotice = '已插入变量';
          render();
          return;
        }
        if (action === 'add-email-image') {
          state.emailImageCount = Math.min(5, (state.emailImageCount || 0) + 1);
          render();
          return;
        }
        if (action === 'remove-email-image') {
          state.emailImageCount = Math.max(0, (state.emailImageCount || 0) - 1);
          render();
          return;
        }
        if (action === 'profile-more') {
          state.drawer = '更多操作';
          render();
          return;
        }
        if (action === 'profile-refresh') {
          state.drawer = '';
          state.pageNotice = '配置已刷新';
          render();
          return;
        }
        if (action === 'profile-history') {
          state.drawer = '版本历史';
          render();
          return;
        }
        if (action === 'sync-models') {
          state.pageNotice = '已同步模型网关目录';
          render();
          return;
        }
        if (action === 'refresh') {
          state.pageNotice = '数据已刷新';
          render();
          return;
        }
        if (action === 'back') {
          selectMenu(
            state.selectedPath.includes('/workflow-runs/') ? '/platform/workflow-runs' : '/platform/workflow-templates',
            state.selectedPath.includes('/workflow-runs/') ? '工作流运行' : '工作流模板'
          );
          return;
        }
        if (action === 'save-form') {
          const missing = [...document.querySelectorAll('[data-form-field][data-form-required="true"]')].find(
            (field) => !String(field.value || '').trim()
          );
          if (missing) {
            state.formError = '请填写必填字段';
            render();
            return;
          }
        }
        if (
          action === 'save-form' &&
          state.selectedPath.split('?')[0] === '/account/security' &&
          state.formMode === 'api-key'
        ) {
          state.formOpen = false;
          state.formMode = 'create';
          state.formData = {};
          state.formError = '';
          state.drawer = '';
          state.rawApiKey = 'sfk_live_prototype_7f9c••••';
          render();
          return;
        }
        if (
          action === 'save-form' ||
          action === 'publish' ||
          action === 'validate' ||
          action === 'run-sample' ||
          action === 'retry' ||
          action === 'complete' ||
          action === 'cancel' ||
          action === 'export' ||
          action === 'send-message' ||
          action === 'new-chat' ||
          action === 'add-node' ||
          action === 'import' ||
          action === 'fullscreen' ||
          action === 'back' ||
          action === 'submit' ||
          action === 'preview' ||
          action === 'discard'
        ) {
          const actionLabel = button.dataset.actionLabel || button.textContent.trim();
          const result = resolveMutation(actionLabel);
          if (result && state.selection) state.rowStatusOverrides[state.selection.key] = result;
          state.formOpen = false;
          state.formMode = 'create';
          state.formData = {};
          state.formError = '';
          state.drawer = '';

          state.pageNotice = '已完成：' + actionLabel;
          render();
          return;
        }
        throw new Error('原型操作缺少处理函数 ' + action);
      },
      true
    );
  }
  const searchInput = document.querySelector('#prototype-search');
  searchInput?.addEventListener('input', (event) => {
    state.searchQuery = event.currentTarget.value;
    render();
    setTimeout(() => {
      const next = document.querySelector('#prototype-search');
      next?.focus();
      next?.setSelectionRange(state.searchQuery.length, state.searchQuery.length);
    }, 0);
  });
  const workflowName = document.querySelector('#workflow-name');
  workflowName?.addEventListener('input', (event) => {
    state.workflowName = event.currentTarget.value;
    state.pageNotice = '未保存';
  });
  document.querySelectorAll('[data-password-field]').forEach((field) =>
    field.addEventListener('input', (event) => {
      state.passwordData[event.currentTarget.dataset.passwordField] = event.currentTarget.value;
    })
  );
  document.querySelectorAll('[data-im-draft]').forEach((field) =>
    field.addEventListener('input', (event) => {
      state.imDraft = event.currentTarget.value;
    })
  );
  document.querySelectorAll('[data-form-field]').forEach((field) =>
    field.addEventListener('input', (event) => {
      state.formData[event.currentTarget.dataset.formField] = event.currentTarget.value;
    })
  );
}
function render() {
  if (!state.menus || !state.routes) return;
  if (state.phase === 'login') renderLogin();
  else renderConsole();
}
// Shared previews are public mock routes. They never unlock the console.
function openSharedPreview() {
  const path = location.hash.slice(1);
  if (!/^\/share\/(?:bi\/dashboard|reports)\/[^/]+$/.test(path)) return false;
  workspaces = createWorkspaces(
    state.tenant,
    (next) => {
      if (!next.startsWith('/share/')) logout();
    },
    logout
  );
  app.replaceChildren(workspaces.host);
  return true;
}
Promise.all([
  fetch('./prototype-menu-manifest.json').then((response) => response.json()),
  fetch('./prototype-manifest.json').then((response) => response.json())
])
  .then(([menus, routes]) => {
    state.menus = menus;
    state.routes = routes;
    if (!openSharedPreview()) render();
  })
  .catch((error) => {
    app.textContent = `原型资源加载失败：${error.message}`;
  });
