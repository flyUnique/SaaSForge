type Filter = { key?: string; label: string; type?: string; wide?: boolean };
type Selection = { key: string; fields: Array<[string, string]> };
type ListState = {
  draft: Record<string, string>;
  applied: Record<string, string>;
  page: number;
  size: number;
  expanded: boolean;
};
type Status = { label: string; tone: string };

export function escapeText(value: unknown) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export function filters(
  fields: Filter[],
  actions = '<button class="button primary" data-action="query">查询</button><button class="button" data-action="reset">重置</button>'
) {
  return `<div class="filter-bar" data-filter-expanded="false">
    <button type="button" class="filter-bar__toggle" data-action="toggle-filter" aria-expanded="false">筛选条件 <span aria-hidden>⌄</span></button>
    <div class="filter-bar__fields">${fields
      .map(({ label, key, wide, type }, index) => {
        const attrs = `aria-label="${escapeText(label)}" data-filter-field="${escapeText(key ?? 'filter-' + index)}"`;
        return `<div class="field ${wide ? 'field-wide' : ''}"><label>${escapeText(label)}</label>
        ${type === 'select' ? `<select ${attrs}><option value="">全部</option></select>` : `<input ${attrs} placeholder="${escapeText(label)}" />`}
      </div>`;
      })
      .join('')}<div class="page-header__actions">${actions}</div></div>
  </div>`;
}

// Cell markup comes from the individual mock page. User-entered values are
// assigned as text/value properties, never interpolated into table markup.
export function table(headers: string[], rows: string[][]) {
  return `<div class="table-shell"><table class="table">
    <thead><tr>${headers.map((header) => `<th>${header}</th>`).join('')}</tr></thead>
    <tbody>${rows.map((row) => `<tr>${row.map((cell) => `<td>${cell}</td>`).join('')}</tr>`).join('')}</tbody>
  </table><div class="table-pagination">
    <span data-total aria-live="polite"></span>
    <div class="table-pagination__actions">
      <label class="table-page-size"><span>每页</span><select aria-label="每页条数" data-action="page-size">
        ${[10, 20, 50, 100].map((size) => `<option value="${size}">${size} 条</option>`).join('')}
      </select></label>
      <button class="button" data-action="page-prev">上一页</button><span data-pages></span>
      <button class="button" data-action="page-next">下一页</button>
    </div>
  </div></div>`;
}

const columns: Record<string, string[]> = {
  '计划编码 / 名称': ['运行计划'],
  调度器: ['调度'],
  '名称 / 编码': ['配置', '名称', '编码'],
  '编码 / 名称': ['HTTP 端点', '名称', '编码'],
  业务类型: ['业务对象'],
  状态: ['状态', '启用状态', '运行状态', '期望状态'],
  触发状态: ['状态'],
  任务状态: ['状态'],
  待办状态: ['状态'],
  资源类型: ['资源', '资源类型'],
  范围: ['范围', '作用域'],
  租户类型: ['类型'],
  包含工具: ['暴露工具'],
  'Server 名称 / 标识': ['名称'],
  搜索来源身份: ['来源 UUID', '本地用户'],
  模型名称或编码: ['网关模型名称', '模型编码'],
  'Data Source 编码': ['Data Source'],
  归属主体类型: ['归属主体'],
  '归属主体 ID': ['归属主体'],
  运行状态: ['状态'],
  'Agent 定义': ['Agent'],
  Provider: ['模型'],
  '供应商消息 ID': ['供应商'],
  版本: ['版本', '报表版本'],
  '报表名称 / 编码': ['报表', '报表编码', '名称']
};

function searchColumns(label: string, headers: string[]) {
  const names = columns[label] ?? label.split(' / ');
  const indexes = headers.flatMap((header, i) =>
    names.some(
      (name) =>
        header === name || (name === '名称' && header.endsWith('名称')) || (name === '编码' && header.endsWith('编码'))
    )
      ? [i]
      : []
  );
  if (indexes.length) return indexes;
  return headers.map((_, i) => i);
}

function cellText(cell: HTMLTableCellElement) {
  return Array.from(cell.childNodes, (node) => node.textContent?.trim())
    .filter(Boolean)
    .join(' ');
}

function connect(
  shell: HTMLElement,
  bar: HTMLElement | undefined,
  list: ListState,
  key: string,
  changes: Record<string, Status>,
  selections: WeakMap<Element, Selection>
) {
  const table = shell.querySelector('table')!;
  const body = table.tBodies[0];
  const headers = Array.from(table.tHead!.rows[0].cells, (cell) => cell.textContent?.trim() ?? '');
  const actionColumn = headers.lastIndexOf('操作') === headers.length - 1 ? headers.length - 1 : headers.length;
  const records = Array.from(body.rows, (row, index) => {
    const cells = Array.from(row.cells).slice(0, actionColumn);
    const rowKey = row.querySelector<HTMLElement>('[data-status-key]')?.dataset.statusKey ?? key + '/' + index;
    row.dataset.recordKey = rowKey;
    const statusIndex = headers.findIndex((header) => header.endsWith('状态'));
    const pill = cells[statusIndex]?.querySelector('.status-pill');
    const override = changes[rowKey];
    if (override && pill) {
      pill.textContent = override.label;
      pill.className = 'status-pill ' + override.tone;
      for (const button of row.querySelectorAll<HTMLButtonElement>('button[data-action-label]')) {
        const label = button.dataset.actionLabel!;
        if (override.label === '已取消' && label === '取消') button.remove();
        if (override.label === '已删除' && label === '删除') button.remove();
        if (/^已[启停]用$/.test(override.label) && /^[启停]用/.test(label)) {
          const next = (override.label === '已启用' ? '停用' : '启用') + label.slice(2);
          button.dataset.actionLabel = next;
          button.textContent = next;
          button.dataset.action = 'confirm';
        }
      }
    }
    const values = cells.map(cellText);
    selections.set(row, { key: rowKey, fields: values.map((value, i) => [headers[i], value]) });
    return { row, cells, values };
  });
  const fields = Array.from(
    bar?.querySelectorAll<HTMLInputElement | HTMLSelectElement>('[data-filter-field]') ?? [],
    (control) => {
      const name = control.dataset.filterField!;
      const label = control.getAttribute('aria-label')!;
      const indexes = searchColumns(label, headers.slice(0, actionColumn));
      const select = control instanceof HTMLSelectElement;
      const values = records.map(({ values, cells }) => {
        if (!select)
          return indexes
            .map((i) => values[i])
            .join(' ')
            .toLowerCase();
        const cell = cells[indexes[0]];
        return cell?.firstChild?.textContent?.trim() ?? '';
      });
      if (select) {
        const options = new Set(values.filter(Boolean));
        if (list.draft[name]) options.add(list.draft[name]);
        options.forEach((value) => control.add(new Option(value, value)));
      }
      control.value = list.draft[name] ?? '';
      control.oninput = control.onchange = () => {
        list.draft[name] = control.value;
      };
      control.onkeydown = (event) => {
        if (event.key === 'Enter' && !event.isComposing && !select) {
          event.preventDefault();
          apply(false);
        }
      };
      return { control, name, values, select };
    }
  );
  const size = shell.querySelector<HTMLSelectElement>('[data-action="page-size"]')!;
  const previous = shell.querySelector<HTMLButtonElement>('[data-action="page-prev"]')!;
  const next = shell.querySelector<HTMLButtonElement>('[data-action="page-next"]')!;
  size.value = String(list.size);
  size.onchange = () => {
    list.size = Number(size.value);
    list.page = 1;
    update();
  };

  function update() {
    const filtered = records.filter((_, i) =>
      fields.every(({ values, name, select }) => {
        const value = list.applied[name]?.trim();
        return !value || (select ? values[i] === value : values[i].includes(value.toLowerCase()));
      })
    );
    const pages = Math.max(1, Math.ceil(filtered.length / list.size));
    list.page = Math.min(pages, Math.max(1, list.page));
    const start = (list.page - 1) * list.size;
    body.replaceChildren(...filtered.slice(start, start + list.size).map((item) => item.row));
    if (!filtered.length) {
      const cell = body.insertRow().insertCell();
      cell.colSpan = headers.length;
      cell.className = 'table-empty';
      cell.textContent = records.length ? '没有符合筛选条件的记录' : '暂无数据';
    }
    shell.querySelector('[data-total]')!.textContent = '共 ' + filtered.length + ' 条';
    shell.querySelector('[data-pages]')!.textContent = '第 ' + list.page + ' / ' + pages + ' 页';
    previous.disabled = list.page <= 1;
    next.disabled = list.page >= pages;
  }

  function apply(reset: boolean) {
    if (reset)
      fields.forEach(({ control }) => {
        control.value = '';
      });
    list.draft = Object.fromEntries(fields.map(({ name, control }) => [name, control.value]));
    list.applied = { ...list.draft };
    list.page = 1;
    update();
  }

  function expand(value: boolean) {
    list.expanded = value;
    bar?.setAttribute('data-filter-expanded', String(value));
    bar?.querySelector('.filter-bar__toggle')?.setAttribute('aria-expanded', String(value));
  }

  previous.onclick = () => {
    list.page--;
    update();
  };
  next.onclick = () => {
    list.page++;
    update();
  };
  if (bar) {
    expand(list.expanded);
    const query = bar.querySelector<HTMLButtonElement>('[data-action="query"]');
    const reset = bar.querySelector<HTMLButtonElement>('[data-action="reset"]');
    const toggle = bar.querySelector<HTMLButtonElement>('[data-action="toggle-filter"]');
    if (query) query.onclick = () => apply(false);
    if (reset) reset.onclick = () => apply(true);
    if (toggle) toggle.onclick = () => expand(!list.expanded);
  }
  update();
}

export function createLists() {
  const lists = new Map<string, ListState>();
  const selections = new WeakMap<Element, Selection>();
  return {
    clear: () => lists.clear(),
    selected: (button: Element) => selections.get(button.closest('tr') ?? button),
    mount(root: HTMLElement, path: string, changes: Record<string, Status>) {
      const tab = root.querySelector<HTMLElement>('.tab[data-active="true"]')?.dataset.tab ?? '';
      let bar: HTMLElement | undefined;
      let mainIndex = 0;
      let detailIndex = 0;
      root.querySelectorAll<HTMLElement>('.filter-bar, .table-shell').forEach((shell) => {
        if (shell.matches('.filter-bar')) {
          bar = shell;
          return;
        }
        const drawer = shell.closest('.drawer-panel, .modal');
        const index = drawer ? 'detail-' + detailIndex++ : 'main-' + mainIndex++;
        const key = [path, tab, index, shell.querySelector('thead')?.textContent].join('|');
        const list = lists.get(key) ?? { draft: {}, applied: {}, page: 1, size: 20, expanded: false };
        lists.set(key, list);
        connect(shell, bar, list, key, changes, selections);
        bar = undefined;
      });
    }
  };
}
