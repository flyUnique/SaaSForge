import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { useResponsiveListFocus } from './useResponsiveListFocus';

afterEach(cleanup);

function Directory({ cards = false, keys = ['a', 'b'], disabled = false }: {
  cards?: boolean;
  keys?: string[];
  disabled?: boolean;
}) {
  const focus = useResponsiveListFocus(cards);
  return <section {...focus}>
    <input aria-label="搜索" />
    {cards ? <ul>{keys.map((key, index) => <li key={index} data-row-key={key}>
      <button disabled={disabled}>查看详情</button>
    </li>)}</ul> : <table><tbody>{keys.map(key => <tr key={key} data-row-key={key}>
      <td><button data-card-action="查看详情">姓名 {key}</button></td>
      <td><button>查看详情</button></td>
    </tr>)}</tbody></table>}
  </section>;
}

function Entries({ cards = false, href = '/template/1' }: { cards?: boolean; href?: string }) {
  const focus = useResponsiveListFocus(cards);
  return <section {...focus}>
    {cards ? <ul><li data-row-key="a"><a href={href}>查看</a><button>查看</button></li></ul>
      : <table><tbody><tr data-row-key="a"><td><a href="/template/1">查看</a></td></tr></tbody></table>}
  </section>;
}

it('keeps a row link separate from a button with the same text', () => {
  const view = render(<Entries />);
  screen.getByRole('link').focus();
  view.rerender(<Entries cards />);
  expect(screen.getByRole('link')).toHaveFocus();
  view.rerender(<Entries />);
  expect(screen.getByRole('link')).toHaveFocus();
});

it('keeps the original field when it collapses behind the card disclosure and returns', () => {
  function Fields({ narrow }: { narrow: boolean }) {
    const focus = useResponsiveListFocus(narrow);
    return <section {...focus}><table><tbody><tr data-row-key="one"><td key={String(narrow)}>
      {narrow ? <button className="record-card__more" aria-expanded="false">更多字段</button> : <button>复制编号</button>}
    </td></tr></tbody></table></section>;
  }
  const view = render(<Fields narrow={false} />);
  screen.getByText('复制编号').focus();
  view.rerender(<Fields narrow />);
  expect(screen.getByText('更多字段')).toHaveFocus();
  view.rerender(<Fields narrow={false} />);
  expect(screen.getByText('复制编号')).toHaveFocus();
});

it('never follows a replacement link to another destination', () => {
  const view = render(<Entries />);
  screen.getByRole('link').focus();
  view.rerender(<Entries cards href="/template/2" />);
  expect(document.body).toHaveFocus();
});

it('maps the active button to the matching card even after a sort', () => {
  const view = render(<Directory />);
  screen.getByText('姓名 b').focus();
  view.rerender(<Directory cards keys={['b', 'a']} />);
  expect(screen.getAllByText('查看详情')[0]).toHaveFocus();
  view.rerender(<Directory />);
  expect(screen.getAllByText('查看详情')[1]).toHaveFocus();
});

it('does not use a removed, duplicate or disabled record as a focus target', () => {
  for (const props of [{ keys: ['a'] }, { keys: ['b', 'b'] }, { disabled: true }]) {
    const view = render(<Directory />);
    screen.getByText('姓名 b').focus();
    view.rerender(<Directory cards {...props} />);
    expect(document.body).toHaveFocus();
    view.unmount();
  }
});

it('leaves an ongoing edit alone and forgets an action removed before a later resize', () => {
  const view = render(<Directory />);
  screen.getByText('姓名 b').focus();
  screen.getByLabelText('搜索').focus();
  view.rerender(<Directory cards />);
  expect(screen.getByLabelText('搜索')).toHaveFocus();
  view.rerender(<Directory />);
  screen.getByText('姓名 b').focus();
  view.rerender(<Directory keys={[]} />);
  view.rerender(<Directory cards />);
  expect(document.body).toHaveFocus();
});
