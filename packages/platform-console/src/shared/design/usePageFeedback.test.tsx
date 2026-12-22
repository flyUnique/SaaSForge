import { cleanup, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { usePageFeedback } from './usePageFeedback';

afterEach(cleanup);

function Subject({ name = 'owner' }: { name?: string }) {
  const { message, feedbackError, clearError } = usePageFeedback();
  return <section aria-label={name}>
    {feedbackError}
    <button onClick={() => message.error(`${name} failure`)}>error</button>
    <button onClick={() => void message.success(`${name} success`)}>success</button>
    <button onClick={() => void message.info(`${name} info`)}>info</button>
    <button onClick={() => void message.warning(`${name} warning`)}>warning</button>
    <button onClick={clearError}>clear error</button>
  </section>;
}

it('clears the current component error after success while still delivering success feedback', async () => {
  renderWithDesign(<Subject />);
  fireEvent.click(screen.getByRole('button', { name: 'error' }));
  expect(screen.getByText('owner failure')).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: 'success' }));
  expect(screen.queryByText('owner failure')).not.toBeInTheDocument();
  expect(await screen.findByText('owner success')).toBeVisible();
});

it.each(['info', 'warning'])('retains an unresolved error when ordinary %s feedback is shown', async (kind) => {
  renderWithDesign(<Subject />);
  fireEvent.click(screen.getByRole('button', { name: 'error' }));
  fireEvent.click(screen.getByRole('button', { name: kind }));
  expect(screen.getByText('owner failure')).toBeVisible();
  expect(await screen.findByText(`owner ${kind}`)).toBeVisible();
});

it('does not clear another component error when a different component succeeds', () => {
  renderWithDesign(<><Subject name="first" /><Subject name="second" /></>);
  fireEvent.click(within(screen.getByRole('region', { name: 'first' })).getByRole('button', { name: 'error' }));
  fireEvent.click(within(screen.getByRole('region', { name: 'second' })).getByRole('button', { name: 'success' }));
  expect(screen.getByText('first failure')).toBeVisible();
});

it('explicitly clears only its own error without announcing success', () => {
  renderWithDesign(<><Subject name="first" /><Subject name="second" /></>);
  const first = within(screen.getByRole('region', { name: 'first' }));
  const second = within(screen.getByRole('region', { name: 'second' }));
  fireEvent.click(first.getByRole('button', { name: 'error' }));
  fireEvent.click(second.getByRole('button', { name: 'error' }));
  fireEvent.click(first.getByRole('button', { name: 'clear error' }));
  expect(screen.queryByText('first failure')).not.toBeInTheDocument();
  expect(screen.getByText('second failure')).toBeVisible();
  expect(screen.queryByText('first success')).not.toBeInTheDocument();
});
