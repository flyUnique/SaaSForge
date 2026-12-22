import { act, screen } from '@testing-library/react';
import { StrictMode, useEffect, useState } from 'react';
import { describe, expect, it } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { useRequestEpoch } from './useRequestEpoch';

describe('query owner lifetime', () => {
  it('does not accept a first-setup response after StrictMode cleanup and a second query', async () => {
    const completions: Array<(value: string) => void> = [];
    function Owner() {
      const requests = useRequestEpoch();
      const [value, setValue] = useState('loading');
      useEffect(() => {
        const isCurrent = requests.begin('detail');
        void new Promise<string>(resolve => completions.push(resolve)).then(next => { if (isCurrent()) setValue(next); });
      }, [requests]);
      return <p>{value}</p>;
    }
    renderWithDesign(<StrictMode><Owner /></StrictMode>);
    expect(completions).toHaveLength(2);
    await act(async () => completions[1]('current detail'));
    expect(screen.getByText('current detail')).toBeInTheDocument();
    await act(async () => completions[0]('old detail'));
    expect(screen.getByText('current detail')).toBeInTheDocument();
    expect(screen.queryByText('old detail')).not.toBeInTheDocument();
  });
});
