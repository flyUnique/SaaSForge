import type { JsonSourceNode } from '../../shared/utils/jsonSource';

/** Normalized editor/API model. Opaque JSON stays as source tokens; transport writers emit their literals. */
export type FileParseFlowResultType = 'BOOLEAN' | 'NUMBER' | 'STRING';
export type FileParseFlowReference = {
  type: 'REFERENCE';
  from: 'STAGE_INPUT' | 'ITEM' | 'NODE_OUTPUT';
  pointer: string;
  node?: string;
  loop?: string;
  optional?: boolean;
  default?: JsonSourceNode;
};
export type FileParseFlowConstant = { type: 'CONSTANT'; value: JsonSourceNode };
export type FileParseFlowEval = {
  type: 'EVAL';
  definition: {
    providerCode: string;
    providerContractVersion: string;
    dialectVersion: string;
    source: string;
  };
  resultType: FileParseFlowResultType;
  inputs: Record<string, FileParseFlowReference | FileParseFlowConstant>;
};
export type FileParseFlowBinding =
  | FileParseFlowReference
  | FileParseFlowConstant
  | FileParseFlowEval;
export type FileParseFlowContentReason = 'FIELD_MISSING' | 'AMBIGUOUS_LAYOUT';
export type FileParseFlowAcceptance = {
  requiredPaths?: string[];
  minimumFieldCount?: number;
  minimumTextLength?: number;
  minimumConfidence?: string;
  expression?: FileParseFlowEval;
};
export type FileParseFlowBranch = { code: string; body: FileParseFlowNode };
export type FileParseFlowAttempt = FileParseFlowBranch & {
  acceptance?: FileParseFlowAcceptance;
};
export type FileParseFlowNode =
  | {
      type: 'TOOL';
      id: string;
      tool: { code: string; version: string };
      inputs: Record<string, FileParseFlowBinding>;
      parameters: JsonSourceNode;
      retry: { maxAttempts: number };
    }
  | {
      type: 'SEQUENCE';
      id: string;
      steps: FileParseFlowNode[];
      yield: FileParseFlowBinding;
    }
  | {
      type: 'SWITCH';
      id: string;
      cases: Array<FileParseFlowBranch & { when: FileParseFlowEval }>;
      default: FileParseFlowBranch;
    }
  | {
      type: 'PARALLEL';
      id: string;
      branches: FileParseFlowBranch[];
      join: 'ALL';
    }
  | {
      type: 'FOREACH';
      id: string;
      items: FileParseFlowBinding;
      parallelism: number;
      maximumItems?: number;
      failurePolicy: 'REQUIRE_ALL' | 'COLLECT_OUTCOMES';
      body: FileParseFlowNode;
    }
  | {
      type: 'FALLBACK';
      id: string;
      attempts: FileParseFlowAttempt[];
      continueOn: {
        qualityRejected: boolean;
        contentReasons: FileParseFlowContentReason[];
      };
    };
export type FileParseFlowDefinition = {
  schemaVersion: 'file-parse-tool-flow/v1';
  body: FileParseFlowNode;
};
export type FileParseFlowNodeType = FileParseFlowNode['type'];
