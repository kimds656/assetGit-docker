import { isValidElement, type ReactNode } from 'react';

/**
 * Git Guides 통합 검색. 화면에 그리기 전의 React 요소에서 글자만 뽑아 찾는다(표·목록·코드 모두).
 * 검색어는 공백으로 나눈 낱말 모두가 들어 있어야 맞음(대소문자 무시). keywords 는 화면에 안 보이는 찾기용 낱말(한국어 등).
 */
export interface SearchSection { h: string; body?: ReactNode; cmd?: string[] }
export interface SearchDoc { slug: string; group: string; title: string; summary: string; keywords?: string; sections: SearchSection[] }
export interface SearchHit { slug: string; title: string; group: string; section?: string; anchor?: string; snippet: string; score: number }

/** React 요소 안의 글자를 이어 붙임. 함수 컴포넌트를 실행하지는 않으므로 children 으로 준 글자만 잡힘. */
export function textOf(node: ReactNode): string {
  if (node == null || typeof node === 'boolean') return '';
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(textOf).join(' ');
  if (isValidElement(node)) {
    const p = node.props as { children?: ReactNode; title?: unknown; alt?: unknown };
    const extra = [p.title, p.alt].filter((v): v is string => typeof v === 'string').join(' ');
    return `${extra} ${textOf(p.children)}`;
  }
  return '';
}

export const anchorOf = (h: string) => h.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
export const termsOf = (q: string) => q.toLowerCase().split(/\s+/).filter(Boolean);
const squash = (s: string) => s.replace(/\s+/g, ' ').trim();

function snippet(text: string, terms: string[], width = 160): string {
  const t = squash(text);
  const low = t.toLowerCase();
  const at = Math.min(...terms.map((x) => low.indexOf(x)).filter((i) => i >= 0), t.length);
  const start = Math.max(0, at - 50);
  const s = t.slice(start, start + width);
  return `${start > 0 ? '… ' : ''}${s}${start + width < t.length ? ' …' : ''}`;
}

export function searchGuides(docs: SearchDoc[], q: string): SearchHit[] {
  const terms = termsOf(q);
  if (!terms.length) return [];
  const all = (s: string) => { const l = s.toLowerCase(); return terms.every((x) => l.includes(x)); };
  const some = (s: string) => { const l = s.toLowerCase(); return terms.some((x) => l.includes(x)); };
  const hits: SearchHit[] = [];
  for (const d of docs) {
    const head = `${d.title} ${d.summary} ${d.keywords ?? ''} ${d.group}`;
    let found = false;
    for (const s of d.sections) {
      const text = `${s.h} ${textOf(s.body)} ${(s.cmd ?? []).join(' ')}`;
      // 낱말이 문서 머리와 이 단락에 나뉘어 있어도 맞음(예: "release approve")
      if (!all(`${head} ${text}`) || !some(text)) continue;
      found = true;
      const score = (some(d.title) ? 4 : 0) + (some(s.h) ? 3 : 0) + (all(text) ? 2 : 0);
      hits.push({ slug: d.slug, title: d.title, group: d.group, section: s.h, anchor: anchorOf(s.h), snippet: snippet(text, terms), score });
    }
    if (!found && all(head)) hits.push({ slug: d.slug, title: d.title, group: d.group, snippet: squash(d.summary), score: some(d.title) ? 5 : 1 });
  }
  return hits.sort((a, b) => b.score - a.score);
}
