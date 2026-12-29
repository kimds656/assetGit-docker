/**
 * 화면 이동 경로(위치 표시용). 주소가 아니라 사람이 실제로 지나온 화면을 기억한다.
 *  - 메뉴·머리글 단추로 이동하면 그 화면부터 새로 시작
 *  - 화면 안 링크로 이동하면 뒤에 붙임. 이미 지나온 화면이면 거기까지 잘라 냄(앞 단계로 돌아감)
 *  - 같은 화면에서 ?탭 만 바뀌거나, 같은 묶음의 옆 화면(/guides/a → /guides/b)으로 가면 마지막 것을 바꿈
 * 값은 주소(경로 + ?쿼리) 목록. 첫 칸 = 들어온 메뉴 화면.
 */
export const pathOf = (full: string) => full.split('?')[0];
const parentOf = (path: string) => { const i = path.lastIndexOf('/'); return i > 0 ? path.slice(0, i) : ''; };

export function nextTrail(trail: string[], full: string, opts: { fromMenu: boolean; max?: number }): string[] {
  const path = pathOf(full);
  if (path === '/') return [];
  if (opts.fromMenu || trail.length === 0) return [full];
  const at = trail.findIndex((e) => pathOf(e) === path);
  if (at >= 0) return [...trail.slice(0, at), full];
  // 같은 묶음 안 옆 화면(예: /guides/a → /guides/b)은 쌓지 않고 마지막을 바꿈
  const lastPath = pathOf(trail[trail.length - 1]);
  if (trail.length > 1 && parentOf(lastPath) && parentOf(lastPath) === parentOf(path)) return [...trail.slice(0, -1), full];
  const next = [...trail, full];
  const max = opts.max ?? 8;
  return next.length > max ? [next[0], ...next.slice(next.length - max + 1)] : next;
}

const KEY = 'assetgit.trail';
export const loadTrail = (): string[] => { try { return JSON.parse(sessionStorage.getItem(KEY) ?? '[]'); } catch { return []; } };
export const saveTrail = (t: string[]) => sessionStorage.setItem(KEY, JSON.stringify(t));
