import { Button, ConfigProvider, theme as antTheme } from 'antd';
import type { ButtonProps, ThemeConfig } from 'antd';
import type { CSSProperties, ReactNode } from 'react';

/**
 * GitHub(Primer) 색·글꼴·모서리. 화면 전체에 쓴다.
 * 파랑 = 링크·선택, 초록 = 만들기·확정(New, Create, Commit changes), 빨강 = 지우기.
 */
export const gh = {
  fg: '#1f2328',
  muted: '#59636e',
  border: '#d1d9e0',
  subtle: '#f6f8fa',
  accent: '#0969da',
  success: '#1f883d',
  successHover: '#1c8139',
  danger: '#d1242f',
  attention: '#9a6700',
  done: '#8250df',
  mono: 'ui-monospace, SFMono-Regular, "SF Mono", Menlo, Consolas, "Liberation Mono", monospace',
};

export const githubTheme: ThemeConfig = {
  algorithm: antTheme.defaultAlgorithm,
  token: {
    colorPrimary: gh.accent,
    colorLink: gh.accent,
    colorText: gh.fg,
    colorTextSecondary: gh.muted,
    colorBorder: gh.border,
    colorBorderSecondary: gh.border,
    colorSuccess: gh.success,
    colorError: gh.danger,
    colorWarning: gh.attention,
    borderRadius: 6,
    fontSize: 14,
    fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans", "Malgun Gothic", Helvetica, Arial, sans-serif',
    fontFamilyCode: gh.mono,
    controlHeight: 32,
  },
  components: {
    Button: { defaultBg: gh.subtle, defaultBorderColor: gh.border, fontWeight: 500, primaryShadow: 'none', defaultShadow: 'none' },
    Table: { headerBg: gh.subtle, headerColor: gh.muted, rowHoverBg: gh.subtle, borderColor: gh.border },
    Card: { headerBg: gh.subtle },
    Tabs: { inkBarColor: '#fd8c73', itemSelectedColor: gh.fg, itemHoverColor: gh.fg },
    Layout: { headerBg: gh.subtle, siderBg: '#ffffff', bodyBg: '#ffffff' },
  },
};

/** 초록 단추(GitHub "New", "Create repository", "Commit changes"). */
export function GreenButton(props: ButtonProps) {
  return (
    <ConfigProvider theme={{ token: { colorPrimary: gh.success, colorPrimaryHover: gh.successHover, colorPrimaryActive: gh.successHover } }}>
      <Button type="primary" {...props} />
    </ConfigProvider>
  );
}

/** GitHub 의 Box: 회색 머리줄 + 테두리 상자. */
export function Box({ title, extra, children, style, danger }: { title?: ReactNode; extra?: ReactNode; children: ReactNode; style?: CSSProperties; danger?: boolean }) {
  const border = danger ? gh.danger : gh.border;
  return (
    <div style={{ border: `1px solid ${border}`, borderRadius: 6, background: '#fff', ...style }}>
      {(title || extra) && (
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '10px 16px', background: danger ? '#fff' : gh.subtle, borderBottom: `1px solid ${border}`, borderRadius: '6px 6px 0 0' }}>
          <div style={{ fontWeight: 600, flex: 1, color: danger ? gh.danger : gh.fg }}>{title}</div>
          {extra}
        </div>
      )}
      <div style={{ padding: 16 }}>{children}</div>
    </div>
  );
}

/** GitHub 의 Counter·Label 같은 작은 둥근 표. */
export function Label({ children, color = gh.muted }: { children: ReactNode; color?: string }) {
  return (
    <span style={{ display: 'inline-block', padding: '0 7px', fontSize: 12, fontWeight: 500, lineHeight: '18px', border: `1px solid ${color}`, color, borderRadius: 24, whiteSpace: 'nowrap' }}>
      {children}
    </span>
  );
}

/** 복사 단추가 달린 명령 블록. */
export function CommandBlock({ lines }: { lines: string[] }) {
  const text = lines.join('\n');
  return (
    <div style={{ position: 'relative', background: gh.subtle, border: `1px solid ${gh.border}`, borderRadius: 6 }}>
      <pre style={{ margin: 0, padding: '12px 16px', fontFamily: gh.mono, fontSize: 12, lineHeight: 1.6, overflowX: 'auto' }}>{text}</pre>
      <Button size="small" style={{ position: 'absolute', top: 8, right: 8 }} onClick={() => navigator.clipboard?.writeText(text)}>Copy</Button>
    </div>
  );
}
