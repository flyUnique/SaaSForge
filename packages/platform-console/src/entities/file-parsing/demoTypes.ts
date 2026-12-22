import type { FileParseGoldenAssertions } from './debugTypes';
export type FileParseDemoReference = {
  profileCode: string;
  profileVersionNo: number;
  sampleFilename: string;
  sampleContentType: string;
  sampleSizeBytes: number;
  sampleChecksumSha256: string;
  description: string;
  instructions: string[];
  expected: string;
  assertions: FileParseGoldenAssertions;
};
