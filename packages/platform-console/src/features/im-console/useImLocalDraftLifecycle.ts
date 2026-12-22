import { useEffect } from 'react';
import { watchImLocalDrafts } from './imOutbox';

export function useImLocalDraftLifecycle() {
  useEffect(() => { watchImLocalDrafts(); }, []);
}
