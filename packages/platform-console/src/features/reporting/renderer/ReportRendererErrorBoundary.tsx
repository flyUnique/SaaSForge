import type { ReactNode } from 'react';
import { Component } from 'react';

export class ReportRendererErrorBoundary extends Component<{ fallback: (error: Error) => ReactNode; children: ReactNode }, { error?: Error }> {
  state: { error?: Error } = {};
  static getDerivedStateFromError(error: Error) { return { error }; }
  render() { return this.state.error === undefined ? this.props.children : this.props.fallback(this.state.error); }
}
