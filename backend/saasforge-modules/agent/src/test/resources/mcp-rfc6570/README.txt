Source: https://github.com/uri-templates/uritemplate-test/tree/4171dac22aa67fc710b3f6df308a50bd08552986
Copyright 2011- The Authors. Apache License 2.0; see LICENSE.

string-scalar-cases.json contains the unchanged templates and expected results from
spec-examples.json, spec-examples-by-section.json and extended-tests.json at this commit.
Only cases whose referenced variables all have defined string values are included.
Unused variables are omitted to meet the platform's exact argument-set contract.
The test prefixes both template and expected URI reference with context://test/ so
relative RFC examples pass the platform's absolute resource URI requirement.

Platform input supports string scalar values only, including scalar explode and all
eight expansion operators. Composite list/map values and omitted referenced variables
are deliberately rejected by Skill publication, rather than claimed as supported.
No upstream expected expansion was changed. Cases: 119.
