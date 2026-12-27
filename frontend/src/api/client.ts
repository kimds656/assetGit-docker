// 화면 → asset-cms 서버 REST. 세션 쿠키 + CSRF(쿠키 XSRF-TOKEN → 헤더 X-XSRF-TOKEN).
export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
  }
}

function csrfToken(): string | undefined {
  return document.cookie
    .split('; ')
    .find((c) => c.startsWith('XSRF-TOKEN='))
    ?.split('=')[1];
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json');
  const method = (init.method ?? 'GET').toUpperCase();
  if (method !== 'GET') {
    const t = csrfToken();
    if (t) headers.set('X-XSRF-TOKEN', decodeURIComponent(t));
  }
  const res = await fetch(`/api${path}`, { ...init, headers, credentials: 'same-origin' });
  if (res.status === 204) return undefined as T;
  const body = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new ApiError(res.status, body.code ?? `HTTP_${res.status}`, body.message ?? 'The request could not be completed.');
  }
  return body as T;
}

export const post = <T>(path: string, data?: unknown) =>
  api<T>(path, { method: 'POST', body: data === undefined ? undefined : JSON.stringify(data) });
export const put = <T>(path: string, data: unknown) => api<T>(path, { method: 'PUT', body: JSON.stringify(data) });
export const del = (path: string) => api<void>(path, { method: 'DELETE' });

/** 큰 파일 올리기: 진행률을 받으려고 XMLHttpRequest 를 쓴다(fetch 는 올리기 진행률이 없음). */
export function uploadForm<T>(path: string, form: FormData, onProgress?: (percent: number) => void): Promise<T> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', `/api${path}`);
    xhr.withCredentials = true;
    const t = csrfToken();
    if (t) xhr.setRequestHeader('X-XSRF-TOKEN', decodeURIComponent(t));
    xhr.upload.onprogress = (e) => { if (e.lengthComputable && onProgress) onProgress(Math.round((e.loaded / e.total) * 100)); };
    xhr.onload = () => {
      let body: { code?: string; message?: string } = {};
      try { body = JSON.parse(xhr.responseText); } catch { /* 본문 없음 */ }
      if (xhr.status >= 200 && xhr.status < 300) resolve(body as T);
      else reject(new ApiError(xhr.status, body.code ?? `HTTP_${xhr.status}`, body.message ?? (xhr.status === 413 ? 'File is too large (2 GB limit).' : 'Upload failed.')));
    };
    xhr.onerror = () => reject(new ApiError(0, 'E_NETWORK', 'Could not connect to the server.'));
    xhr.send(form);
  });
}
