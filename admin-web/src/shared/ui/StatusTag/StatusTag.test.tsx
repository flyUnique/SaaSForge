import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { StatusTag } from './StatusTag';

describe('StatusTag', () => {
  it('renders the status label', () => {
    render(<StatusTag tone="success">已完成</StatusTag>);

    expect(screen.getByText('已完成')).toBeInTheDocument();
  });
});
