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
