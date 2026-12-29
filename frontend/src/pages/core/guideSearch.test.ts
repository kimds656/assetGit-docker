import { createElement as h } from 'react';
import { describe, expect, it } from 'vitest';
import { anchorOf, searchGuides, textOf, type SearchDoc } from './guideSearch';

const docs: SearchDoc[] = [
  { slug: 'a', group: 'G', title: 'Production release', summary: 'Release main', keywords: '운영 반영',
    sections: [
      { h: 'Steps', body: h('ol', null, h('li', null, 'Someone else ', h('b', null, 'approves'), ' it')) },
      { h: 'Hotfix', cmd: ['git switch -c hotfix/x origin/main'] },
    ] },
  { slug: 'b', group: 'G', title: 'git push', summary: 'Upload', sections: [{ h: 'Push', body: 'db-me runs' }] },
];

describe('guide search', () => {
  it('reads text inside nested elements', () => {
    expect(textOf(h('div', null, 'a ', [h('b', { key: 1 }, 'b'), 'c']))).toContain('b');
  });
  it('finds words inside tables, lists and commands', () => {
    expect(searchGuides(docs, 'approves')[0]).toMatchObject({ slug: 'a', section: 'Steps', anchor: 'steps' });
    expect(searchGuides(docs, 'hotfix/x')[0].section).toBe('Hotfix');
    expect(searchGuides(docs, 'DB-ME')[0].slug).toBe('b');
  });
  it('matches Korean keywords and needs every word', () => {
    expect(searchGuides(docs, '운영').map((x) => x.slug)).toEqual(['a']);
    expect(searchGuides(docs, 'push approves')).toEqual([]);
    expect(searchGuides(docs, '  ')).toEqual([]);
  });
  it('makes anchors from headings', () => {
    expect(anchorOf('Step 1 — Gitea server')).toBe('step-1-gitea-server');
  });
});
