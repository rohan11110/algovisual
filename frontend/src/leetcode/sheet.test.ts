// Every problem in the Core Patterns sheet opens in the visualizer: its LeetCode template is
// understood and its example input builds into Java values.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { buildProgram, detect, unsupported } from './harness';

interface Problem {
  slug: string;
  template: string;
  exampleInput: string;
}

const sheet = JSON.parse(readFileSync(join(__dirname, '../../../backend-java/api/src/main/resources/sheets/core.json'), 'utf8')) as {
  sections: { problems: Problem[] }[];
};
const problems = sheet.sections.flatMap((s) => s.problems);

/** Problems whose inputs are LeetCode's own graph/tree classes that text cannot describe. */
const NOT_BUILDABLE = new Set(['clone-graph']);

describe('Core Patterns templates in the visualizer', () => {
  it.each(problems.map((p) => [p.slug, p] as const))('%s', (slug, p) => {
    const h = detect(p.template);
    expect(['method', 'design']).toContain(h.kind);
    if (NOT_BUILDABLE.has(slug)) {
      expect(unsupported(h).length).toBeGreaterThan(0);
      return;
    }
    expect(unsupported(h)).toEqual([]);
    expect(() => buildProgram(p.template, h, p.exampleInput)).not.toThrow();
  });
});
