import { create } from 'zustand';

export interface CurrentUser {
  loginName: string;
  giteaUsername: string;
  displayName: string | null;
  roles: string[];
}

interface SessionState {
  user: CurrentUser | null;
  systemId: string | null; // 머리글에서 고른 시스템(SCM-005). null = 전체
  setUser: (u: CurrentUser | null) => void;
  setSystem: (id: string | null) => void;
}

const SYSTEM_KEY = 'assetgit.system';

// 고른 시스템은 새로고침·링크로 들어와도 유지한다(브라우저에만 둔다).
export const useSession = create<SessionState>((set) => ({
  user: null,
  systemId: localStorage.getItem(SYSTEM_KEY),
  setUser: (user) => set({ user }),
  setSystem: (systemId) => {
    if (systemId) localStorage.setItem(SYSTEM_KEY, systemId); else localStorage.removeItem(SYSTEM_KEY);
    set({ systemId });
  },
}));

export const isPortalAdmin = (u: CurrentUser | null) => !!u?.roles.includes('PORTAL_ADMIN');
