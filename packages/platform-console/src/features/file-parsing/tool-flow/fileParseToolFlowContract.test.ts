import { describe, expect, it } from 'vitest';
import {
  parseFileParseFlowDefinition,
  serializeFileParseFlowDefinition
} from '../../../shared/api/fileParsingToolFlowContract';
import { parseJsonSource } from '../../../shared/utils/jsonSource';

const tool = (id = 'extract') =>
  `{"type":"TOOL","id":"${id}","tool":{"code":"registered.extract","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}`;
const flow = (body: string) =>
  `{"schemaVersion":"file-parse-tool-flow/v1","body":${body}}`;
const evalBinding = `{"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1","dialectVersion":"SAFE_V1","source":"input.length > 10"},"resultType":"BOOLEAN","inputs":{"length":{"type":"CONSTANT","value":11}}}`;

describe('typed Tool Flow source contract', () => {
  it('preserves exact constant and parameter numbers without treating them as identities', () => {
    const source = flow(
      `{"type":"SEQUENCE","id":"root","steps":[${tool().replace('"parameters":{}', '"parameters":{"decimal":0.123456789012345678901}')}],"yield":{"type":"CONSTANT","value":{"amount":9007199254740993,"fraction":0.000000000000000000001}}}`
    );
    const parsed = parseFileParseFlowDefinition(parseJsonSource(source));
    const encoded = serializeFileParseFlowDefinition(parsed);
    expect(encoded).toContain('9007199254740993');
    expect(encoded).toContain('0.123456789012345678901');
    expect(encoded).toContain('0.000000000000000000001');
    expect(parseFileParseFlowDefinition(parseJsonSource(encoded))).toEqual(
      parsed
    );
  });

  it('accepts the six actual structured node contracts and typed conditions', () => {
    const nodes = [
      tool(),
      `{"type":"SEQUENCE","id":"seq","steps":[${tool()}],"yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"extract","pointer":""}}`,
      `{"type":"SWITCH","id":"choice","cases":[{"code":"text","when":${evalBinding},"body":${tool()}}],"default":{"code":"otherwise","body":${tool('backup')}}}`,
      `{"type":"PARALLEL","id":"both","join":"ALL","branches":[{"code":"a","body":${tool()}}]}`,
      `{"type":"FOREACH","id":"pages","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"parallelism":4,"failurePolicy":"REQUIRE_ALL","body":${tool()}}`,
      `{"type":"FALLBACK","id":"alternatives","attempts":[{"code":"primary","body":${tool()}}],"continueOn":{"qualityRejected":true,"contentReasons":["FIELD_MISSING"]}}`
    ];
    for (const source of nodes)
      expect(
        parseFileParseFlowDefinition(parseJsonSource(flow(source))).body.type
      ).toBe(JSON.parse(source).type);
  });

  it('round trips the explicit collection bound and rejects unsafe item limits', () => {
    const loop = (maximumItems: string) =>
      flow(
        `{"type":"FOREACH","id":"pages","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"parallelism":4,"maximumItems":${maximumItems},"failurePolicy":"REQUIRE_ALL","body":${tool()}}`
      );
    const parsed = parseFileParseFlowDefinition(parseJsonSource(loop('7')));
    expect(serializeFileParseFlowDefinition(parsed)).toContain(
      '"maximumItems":7'
    );
    expect(
      parseFileParseFlowDefinition(
        parseJsonSource(serializeFileParseFlowDefinition(parsed))
      )
    ).toEqual(parsed);
    for (const invalid of ['0', '-1', '10001', '1.5', '"7"'])
      expect(() =>
        parseFileParseFlowDefinition(parseJsonSource(loop(invalid)))
      ).toThrow();
  });

  it('rejects unknown types, duplicate IDs, numeric versions, layout and frozen identity overrides', () => {
    for (const source of [
      tool().replace('"TOOL"', '"SCRIPT"'),
      tool().replace('"version":"1"', '"version":1'),
      tool().replace('"id":"extract"', '"id":12'),
      tool().replace('"retry":', '"layout":{},"retry":'),
      `{"type":"SEQUENCE","id":"root","steps":[${tool()},${tool()}],"yield":{"type":"CONSTANT","value":true}}`
    ]) {
      expect(() =>
        parseFileParseFlowDefinition(parseJsonSource(flow(source)))
      ).toThrow();
    }
    expect(() =>
      parseFileParseFlowDefinition(
        parseJsonSource(
          flow(tool()).replace('"body":', '"frozenFlow":{},"body":')
        )
      )
    ).toThrow();
  });

  it('does not coerce a condition or supply an implicit optional default', () => {
    expect(() =>
      parseFileParseFlowDefinition(
        parseJsonSource(
          flow(
            `{"type":"SWITCH","id":"choice","cases":[{"code":"a","when":${evalBinding.replace('"BOOLEAN"', '"NUMBER"')},"body":${tool()}}],"default":{"code":"b","body":${tool('other')}}}`
          )
        )
      )
    ).toThrow();
    expect(() =>
      parseFileParseFlowDefinition(
        parseJsonSource(
          flow(
            `{"type":"SEQUENCE","id":"seq","steps":[],"yield":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/maybe","optional":true}}`
          )
        )
      )
    ).toThrow();
  });

  it('rejects a 257th node and concurrency above the actual shared ceiling', () => {
    const nodes = Array.from({ length: 256 }, (_, index) =>
      tool(`tool${index}`)
    );
    expect(() =>
      parseFileParseFlowDefinition(
        parseJsonSource(
          flow(
            `{"type":"SEQUENCE","id":"root","steps":[${nodes.join(',')}],"yield":{"type":"CONSTANT","value":true}}`
          )
        )
      )
    ).toThrow();
    expect(() =>
      parseFileParseFlowDefinition(
        parseJsonSource(
          flow(
            `{"type":"FOREACH","id":"pages","items":{"type":"CONSTANT","value":[]},"parallelism":33,"failurePolicy":"REQUIRE_ALL","body":${tool()}}`
          )
        )
      )
    ).toThrow();
  });
});

describe('fallback quality acceptance', () => {
  const acceptance = (fields: string) => parseFileParseFlowDefinition(parseJsonSource(flow(
    `{"type":"FALLBACK","id":"choose","attempts":[{"code":"primary","body":${tool()},"acceptance":{"requiredPaths":[],${fields}}}],"continueOn":{"qualityRejected":true,"contentReasons":[]}}`
  )));
  it.each(['minimumFieldCount', 'minimumTextLength'])('bounds %s to a nonnegative int32', field => {
    for (const value of ['-1', '1.5', '2147483648']) {
      expect(() => acceptance(`"${field}":${value}`)).toThrow();
    }
    expect(serializeFileParseFlowDefinition(acceptance(`"${field}":2147483647`))).toContain(`"${field}":2147483647`);
  });

  it.each(['1.0000000000000000001', '-1e-400', '10000000000000001e-16'])('rejects %s without rounding', confidence => {
    expect(() => acceptance('"minimumConfidence":' + confidence)).toThrow();
  });

  it.each(['0', '1.00', '100e-2', '0.9999999999999999999','1e-400'])('round trips %s verbatim', confidence => {
    const field = '"minimumConfidence":' + confidence;
    expect(serializeFileParseFlowDefinition(acceptance(field))).toContain(field);
  });
});
