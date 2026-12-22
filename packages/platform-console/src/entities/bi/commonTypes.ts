export type BiId = string;
export type BiVersionNo = string;

export const biVersionStatuses = ['DRAFT', 'PUBLISHED', 'ARCHIVED', 'WITHDRAWN'] as const;
export type BiVersionStatus = (typeof biVersionStatuses)[number];

export const biScalarTypes = ['STRING', 'BOOLEAN', 'DATE', 'DATETIME', 'INTEGER', 'DECIMAL'] as const;
export type BiScalarType = (typeof biScalarTypes)[number];

export type BiScalar = string | number | boolean | null;
export type BiScalarPayloadType = BiScalarType | 'NULL' | 'INSTANT';
export type BiScalarPayload = {
  type: BiScalarPayloadType;
  value: BiScalar;
};

export type BiValidationResult = {
  valid: boolean;
  contentDigest: string;
  issues: unknown[];
  validatedAt: string;
};

export type BiPageQuery = {
  pageNo: number;
  pageSize: number;
};

export type BiResourceListQuery = BiPageQuery & {
  keyword?: string;
  enabled?: boolean;
  versionStatus?: BiVersionStatus;
};

export type BiExpectedVersionPayload = {
  expectedVersionNo: BiVersionNo;
};

export type BiMetadataPayload = {
  name: string;
  description?: string;
  expectedVersionNo: BiVersionNo;
};
