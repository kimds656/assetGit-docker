import type { CSSProperties, ReactNode } from 'react';
import { gh } from '../theme';

/** GitHub 의 왼쪽 메뉴(ActionList/NavList) 한 줄. key 가 없으면 머리글(group), divider 면 구분선. */
export type SideItem =
  | { key: string; label: ReactNode; icon?: ReactNode; count?: number | null; extra?: ReactNode }
  | { group: string }
  | { divider: true };

/** GitHub 왼쪽 메뉴: 고른 줄은 회색 바탕 + 왼쪽 파란 막대. */
export function SideNav({ items, active, onSelect, title }: { items: SideItem[]; active: string; onSelect: (key: string) => void; title?: ReactNode }) {
  return (
    <nav style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
      {title && <div style={{ fontSize: 20, fontWeight: 600, padding: '4px 8px 12px' }}>{title}</div>}
      {items.map((it, i) => {
        if ('divider' in it) return <div key={`d${i}`} style={{ height: 1, background: gh.border, margin: '8px 8px' }} />;
        // 묶음 이름: 메뉴 줄과 헷갈리지 않게 대문자 · 굵게 · 옅은 바탕 · 왼쪽 색 막대
        if ('group' in it) return (
          <div key={`g${i}`} role="heading" aria-level={3}
            style={{ margin: i > 0 ? '12px 0 4px' : '0 0 4px', padding: '5px 8px', fontSize: 11, fontWeight: 700, letterSpacing: '0.06em', textTransform: 'uppercase',
              color: gh.fg, background: gh.subtle, borderLeft: `3px solid ${gh.accent}`, borderRadius: 4 }}>{it.group}</div>
        );
        const on = it.key === active;
        return (
          <button key={it.key} type="button" onClick={() => onSelect(it.key)} aria-current={on ? 'page' : undefined}
            style={{
              position: 'relative', display: 'flex', alignItems: 'center', gap: 8, width: '100%', textAlign: 'left',
              padding: '6px 8px', border: 0, borderRadius: 6, cursor: 'pointer', font: 'inherit', color: gh.fg,
              background: on ? '#eff2f5' : 'transparent', fontWeight: on ? 600 : 400,
            }}>
            {on && <span style={{ position: 'absolute', left: -8, top: 6, bottom: 6, width: 4, borderRadius: 4, background: gh.accent }} />}
            {it.icon && <span style={{ color: gh.muted, display: 'inline-flex' }}>{it.icon}</span>}
            <span style={{ flex: 1, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{it.label}</span>
            {it.count ? <Count n={it.count} /> : null}
            {it.extra}
          </button>
        );
      })}
    </nav>
  );
}

/** 왼쪽 메뉴 + 본문(GitHub 저장소 Issues·Pull requests·Actions·Settings 화면 꼴). 좁으면 메뉴가 위로 쌓인다. */
export function SidebarLayout({ side, children, sideWidth = 240, style }: { side: ReactNode; children: ReactNode; sideWidth?: number; style?: CSSProperties }) {
  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'stretch', minHeight: 'calc(100vh - 120px)', ...style }}>
      <aside style={{ flex: `1 1 ${sideWidth}px`, maxWidth: sideWidth + 40, borderRight: `1px solid ${gh.border}`, padding: '16px 8px 16px 16px', boxSizing: 'border-box' }}>
        {side}
      </aside>
      <div style={{ flex: '999 1 560px', minWidth: 0, padding: '24px 32px', boxSizing: 'border-box' }}>
        <div style={{ maxWidth: 1110, margin: '0 auto' }}>{children}</div>
      </div>
    </div>
  );
}

/** GitHub 의 Counter. */
export function Count({ n, tone }: { n?: number | null; tone?: 'attention' }) {
  if (n === undefined || n === null) return null;
  return (
    <span style={{
      display: 'inline-block', minWidth: 20, padding: '0 6px', borderRadius: 999, fontSize: 12, fontWeight: 500, lineHeight: '18px', textAlign: 'center',
      background: tone === 'attention' ? '#fff8c5' : '#e6eaef', color: gh.fg, border: tone === 'attention' ? '1px solid #d4a72c' : '1px solid transparent',
    }}>{n}</span>
  );
}

/** GitHub 저장소 탭(UnderlineNav): 고른 탭 아래 주황 줄. */
export function UnderlineNav({ items, active, onSelect }: { items: { key: string; label: ReactNode; icon?: ReactNode; count?: number | null; tone?: 'attention' }[]; active: string; onSelect: (key: string) => void }) {
  return (
    <nav aria-label="Repository" style={{ display: 'flex', gap: 4, overflowX: 'auto' }}>
      {items.map((it) => {
        const on = it.key === active;
        return (
          <button key={it.key} type="button" onClick={() => onSelect(it.key)} aria-current={on ? 'page' : undefined}
            style={{
              display: 'flex', alignItems: 'center', gap: 8, padding: '8px 8px 10px', border: 0, background: 'none', cursor: 'pointer',
              font: 'inherit', color: gh.fg, whiteSpace: 'nowrap', fontWeight: on ? 600 : 400,
              borderBottom: `2px solid ${on ? '#fd8c73' : 'transparent'}`, marginBottom: -1,
            }}>
            {it.icon && <span style={{ color: gh.muted, display: 'inline-flex' }}>{it.icon}</span>}
            {it.label}
            {it.count ? <Count n={it.count} tone={it.tone} /> : null}
          </button>
        );
      })}
    </nav>
  );
}

/** 회색 띠(머리글 바로 아래, 화면 가로 전체). 저장소 이름·탭이 여기에 들어간다. */
export function Band({ children }: { children: ReactNode }) {
  return <div style={{ background: gh.subtle, borderBottom: `1px solid ${gh.border}`, padding: '0 16px' }}>{children}</div>;
}
