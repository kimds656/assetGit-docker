import { useEffect, useState } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { Spin } from 'antd';
import { api } from './api/client';
import { CurrentUser, isPortalAdmin, useSession } from './store/session';
import AppLayout from './layout/AppLayout';
import LoginPage from './pages/core/LoginPage';
import HomePage from './pages/core/HomePage';
import ReposPage from './pages/core/ReposPage';
import GiteaServerPage from './pages/admin/GiteaServerPage';
import DbConnectionsPage from './pages/admin/DbConnectionsPage';

export default function App() {
  const { user, setUser } = useSession();
  const [checking, setChecking] = useState(true);

  useEffect(() => {
    api<CurrentUser>('/auth/me')
      .then(setUser)
      .catch(() => setUser(null))
      .finally(() => setChecking(false));
  }, [setUser]);

  if (checking) return <Spin style={{ margin: 80 }} />;
  if (!user) return <LoginPage />;

  return (
    <Routes>
      <Route element={<AppLayout />}>
        <Route index element={<HomePage />} />
        <Route path="repos" element={<ReposPage />} />
        {isPortalAdmin(user) && (
          <>
            <Route path="admin/gitea-server" element={<GiteaServerPage />} />
            <Route path="admin/db-connections" element={<DbConnectionsPage />} />
          </>
        )}
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}
