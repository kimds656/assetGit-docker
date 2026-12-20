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

export const useSession = create<SessionState>((set) => ({
  user: null,
  systemId: null,
  setUser: (user) => set({ user }),
  setSystem: (systemId) => set({ systemId }),
}));

export const isPortalAdmin = (u: CurrentUser | null) => !!u?.roles.includes('PORTAL_ADMIN');
