import { createContext } from 'react';
import type { FlowBindingContext } from './fileParseFlowSchemas';

export const FlowBindingSchemaContext = createContext<
  FlowBindingContext | undefined
>(undefined);
