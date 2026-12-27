// Gitea 통로(/api/gitea/...): Gitea API v1 경로를 그대로 쓴다. 서버가 로그인한 사람으로서(Sudo) 넘긴다.
// admin: true 면 서비스 계정(사이트 관리자)으로 부른다(포털 관리자만).
import { useQuery } from '@tanstack/react-query';
import { ApiError, api } from './client';

export interface GOpts { admin?: boolean }

function url(path: string, opts?: GOpts) {
  if (!opts?.admin) return `/gitea${path}`;
  return `/gitea${path}${path.includes('?') ? '&' : '?'}_as=admin`;
}

const body = (data?: unknown) => (data === undefined ? undefined : JSON.stringify(data));

export const g = {
  get: <T>(path: string, opts?: GOpts) => api<T>(url(path, opts)),
  post: <T>(path: string, data?: unknown, opts?: GOpts) => api<T>(url(path, opts), { method: 'POST', body: body(data ?? {}) }),
  put: <T>(path: string, data?: unknown, opts?: GOpts) => api<T>(url(path, opts), { method: 'PUT', body: body(data) }),
  patch: <T>(path: string, data: unknown, opts?: GOpts) => api<T>(url(path, opts), { method: 'PATCH', body: body(data) }),
  del: (path: string, data?: unknown, opts?: GOpts) => api<void>(url(path, opts), { method: 'DELETE', body: body(data) }),
  form: <T>(path: string, form: FormData, opts?: GOpts) => api<T>(url(path, opts), { method: 'POST', body: form }),
  /** 목록 + 전체 건수(X-Total-Count). */
  async list<T>(path: string, opts?: GOpts): Promise<{ items: T[]; total: number }> {
    const res = await fetch(`/api${url(path, opts)}`, { credentials: 'same-origin' });
    const b = await res.json().catch(() => ({}));
    if (!res.ok) throw new ApiError(res.status, b.code ?? `HTTP_${res.status}`, b.message ?? 'The request could not be completed.');
    const items: T[] = Array.isArray(b) ? b : (b.data ?? b.workflow_runs ?? b.workflows ?? b.runners ?? b.jobs ?? b.secrets ?? b.variables ?? []);
    const t = res.headers.get('X-Total-Count');
    return { items, total: t ? Number(t) : (b.total_count ?? items.length) };
  },
};

/** 화면에서 많이 쓰는 꼴: GET 한 번. */
export function useG<T>(path: string | null, opts?: GOpts & { enabled?: boolean }) {
  return useQuery({
    queryKey: ['g', path, !!opts?.admin],
    queryFn: () => g.get<T>(path as string, opts),
    enabled: !!path && opts?.enabled !== false,
  });
}

export function useGList<T>(path: string | null, opts?: GOpts & { enabled?: boolean }) {
  return useQuery({
    queryKey: ['gl', path, !!opts?.admin],
    queryFn: () => g.list<T>(path as string, opts),
    enabled: !!path && opts?.enabled !== false,
  });
}

/** 경로 조각 인코딩. */
export const enc = encodeURIComponent;

// 자주 쓰는 Gitea 모양(필요한 칸만)
export interface GUser { id: number; login: string; full_name?: string; email?: string; avatar_url?: string; is_admin?: boolean }
export interface GLabel { id: number; name: string; color: string; description?: string; exclusive?: boolean }
export interface GMilestone { id: number; title: string; description?: string; state: string; open_issues: number; closed_issues: number; due_on?: string | null }
export interface GIssue {
  id: number; number: number; title: string; body: string; state: string; user: GUser; labels: GLabel[];
  milestone?: GMilestone | null; assignees?: GUser[] | null; comments: number; created_at: string; updated_at: string;
  closed_at?: string | null; pull_request?: unknown; html_url?: string;
}
export interface GComment { id: number; body: string; user: GUser; created_at: string; updated_at: string }
export interface GTeam { id: number; name: string; description?: string; permission: string; units?: string[]; units_map?: Record<string, string>; includes_all_repositories?: boolean; can_create_org_repo?: boolean }
