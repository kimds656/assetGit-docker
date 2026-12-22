// 형상관리 공지(결정 R3): 목록은 /api/notices, 읽음 표시는 브라우저에 마지막으로 본 시각만 둔다.
export interface Notice {
  noticeId: number; systemId: string | null; kind: string; level: 'INFO' | 'WARN' | 'OK' | 'ERROR'; title: string; body: string | null;
  link: string | null; createdBy: string; createdAt: string; talkResult: string | null;
}
export const NOTICE_SEEN_KEY = 'asset-cms.notice-seen';

export function unseen(list: Notice[] | undefined): number {
  const seen = localStorage.getItem(NOTICE_SEEN_KEY);
  if (!list) return 0;
  const t = seen ? Date.parse(seen) : 0;
  return list.filter((n) => Date.parse(n.createdAt) > t).length;
}
