/** 시각을 "2026-12-20 15:00" 형태로. 값이 없으면 빈 칸. */
export function fmtTime(v?: string | null): string {
  if (!v) return '';
  const d = new Date(v);
  if (Number.isNaN(d.getTime())) return v;
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

/** 커밋 메시지 첫 줄. */
export const firstLine = (m?: string) => (m ?? '').split('\n')[0];

export const shortSha = (s?: string) => (s ?? '').slice(0, 10);

export interface Page<T> {
  items: T[];
  total: number;
}

/** GitHub 처럼 "3일 전". 30일이 넘으면 날짜. */
export function ago(v?: string | null): string {
  if (!v) return '';
  const d = new Date(v).getTime();
  if (Number.isNaN(d)) return v;
  const s = Math.max(0, (Date.now() - d) / 1000);
  const plural = (n: number, unit: string) => `${n} ${unit}${n === 1 ? '' : 's'} ago`;
  if (s < 60) return 'just now';
  if (s < 3600) return plural(Math.floor(s / 60), 'minute');
  if (s < 86400) return plural(Math.floor(s / 3600), 'hour');
  if (s < 86400 * 2) return 'yesterday';
  if (s < 86400 * 30) return plural(Math.floor(s / 86400), 'day');
  const dt = new Date(d);
  const opts: Intl.DateTimeFormatOptions = { month: 'short', day: 'numeric' };
  if (dt.getFullYear() !== new Date().getFullYear()) opts.year = 'numeric';
  return `on ${dt.toLocaleDateString('en-US', opts)}`;
}

export const fmtBytes = (n: number) =>
  n >= 1 << 30 ? `${(n / (1 << 30)).toFixed(1)} GB` : n >= 1 << 20 ? `${(n / (1 << 20)).toFixed(1)} MB` : n >= 1024 ? `${(n / 1024).toFixed(1)} KB` : `${n} B`;

/** 1 comment, 2 comments */
export const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`;
