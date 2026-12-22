import { render } from '@testing-library/react';
import type { RenderOptions } from '@testing-library/react';
import type { ReactElement } from 'react';
import { DesignProvider } from '../shared/design/DesignProvider';

/** Explicit visual context for fixtures. Authentication still belongs to each test. */
export function renderWithDesign(ui: ReactElement, options?: Omit<RenderOptions, 'wrapper'>) {
  return render(ui, { ...options, wrapper: DesignProvider });
}
