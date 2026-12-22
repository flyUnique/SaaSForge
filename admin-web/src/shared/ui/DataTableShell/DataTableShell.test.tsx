import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { DataTableShell } from './DataTableShell';

type Row = {
  id: string;
  name: string;
};

describe('DataTableShell', () => {
  afterEach(() => {
    cleanup();
  });

  it('renders standard pagination metadata and forwards page changes', async () => {
    const user = userEvent.setup();
    const onPageChange = vi.fn();

    render(
      <DataTableShell<Row>
        title="订单列表"
        columns={[{ title: '名称', dataIndex: 'name' }]}
        dataSource={[{ id: 'row-1', name: '订单 1' }]}
        pagination={{
          pageNo: 1,
          pageSize: 20,
          total: 41,
          onChange: onPageChange
        }}
      />
    );

    expect(screen.getByText('共 41 条')).toBeInTheDocument();
    await user.click(screen.getByTitle('2'));

    expect(onPageChange).toHaveBeenCalledWith(2, 20);
  });

  it('keeps wide fixed-column tables inside a horizontal scroll container', () => {
    const { container } = render(
      <DataTableShell<Row>
        title="审计日志"
        columns={[
          { title: '发生时间', dataIndex: 'name', width: 180 },
          { title: '操作', dataIndex: 'name', width: 220 },
          { title: '资源', dataIndex: 'name', width: 220 },
          { title: '主体', dataIndex: 'name', width: 220 },
          { title: 'Trace ID', dataIndex: 'name', width: 260 },
          { title: '查看', dataIndex: 'name', fixed: 'right', width: 100 }
        ]}
        dataSource={[]}
        scrollX="max-content"
      />
    );

    expect(container.querySelector('.ant-table-scroll-horizontal')).toBeInTheDocument();
  });

  it('renders title and toolbar in a wrapping shell header instead of squeezing the card title', () => {
    const { container } = render(
      <DataTableShell<Row>
        title="工作流运行"
        toolbar={<div>筛选工具栏</div>}
        columns={[{ title: '名称', dataIndex: 'name' }]}
        dataSource={[]}
      />
    );

    expect(container.querySelector('.data-table-shell__header')).toBeInTheDocument();
    expect(container.querySelector('.ant-card-extra')).not.toBeInTheDocument();
    expect(screen.getByText('工作流运行')).toHaveClass('data-table-shell__title');
    expect(screen.getByText('筛选工具栏')).toBeInTheDocument();
  });

  it('renders a toolbar without reserving title space when no title is provided', () => {
    const { container } = render(
      <DataTableShell<Row>
        toolbar={<div>筛选工具栏</div>}
        columns={[{ title: '名称', dataIndex: 'name' }]}
        dataSource={[]}
      />
    );

    expect(container.querySelector('.data-table-shell__header')).toBeInTheDocument();
    expect(container.querySelector('.data-table-shell__title')).not.toBeInTheDocument();
    expect(screen.getByText('筛选工具栏')).toBeInTheDocument();
  });

  it('keeps long tables inside a vertical scroll container', () => {
    const { container } = render(
      <DataTableShell<Row>
        title="发放记录"
        columns={[{ title: '名称', dataIndex: 'name' }]}
        dataSource={[{ id: 'row-1', name: '记录 1' }]}
        scrollY={360}
      />
    );

    const tableBody = container.querySelector('.ant-table-body');
    expect(tableBody).toBeInTheDocument();
    expect(tableBody).toHaveStyle({ maxHeight: '360px' });
  });
});
