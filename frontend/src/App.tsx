import { useEffect, useState } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { Spin } from 'antd';
import { api } from './api/client';
import { CurrentUser, isPortalAdmin, useSession } from './store/session';
import AppLayout from './layout/AppLayout';
import LoginPage from './pages/core/LoginPage';
import HomePage from './pages/core/HomePage';
import GitGuidesPage from './pages/core/GitGuidesPage';
import ReposPage from './pages/core/ReposPage';
import MyIssuesPage from './pages/core/MyIssuesPage';
import RepoPage from './pages/repo/RepoPage';
import CommitPage from './pages/repo/CommitPage';
import PullPage from './pages/repo/PullPage';
import PullNewPage from './pages/repo/PullNewPage';
import DbLocksPage from './pages/ext/dbconfig/DbLocksPage';
import GiteaServerPage from './pages/admin/GiteaServerPage';
import DbConnectionsPage from './pages/admin/DbConnectionsPage';
import DbEnvironmentsPage from './pages/admin/DbEnvironmentsPage';
import RepoNewPage from './pages/core/RepoNewPage';
import UploadPage from './pages/repo/UploadPage';
import IssuePage from './pages/repo/IssuePage';
import OrgsPage from './pages/org/OrgsPage';
import OrgPage from './pages/org/OrgPage';
import NotificationsPage from './pages/user/NotificationsPage';
import MySettingsPage from './pages/user/MySettingsPage';
import UsersPage from './pages/admin/UsersPage';
import OrgsAdminPage from './pages/admin/OrgsAdminPage';
import SystemsAdminPage from './pages/admin/SystemsAdminPage';
import SiteAdminPage from './pages/admin/SiteAdminPage';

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
        <Route path="guides" element={<GitGuidesPage />} />
        <Route path="guides/:slug" element={<GitGuidesPage />} />
        <Route path="repos" element={<ReposPage />} />
        <Route path="issues" element={<MyIssuesPage key="issues" kind="issues" />} />
        <Route path="pulls" element={<MyIssuesPage key="pulls" kind="pulls" />} />
        <Route path="repos/:owner/:repo" element={<RepoPage />} />
        <Route path="repos/:owner/:repo/upload" element={<UploadPage />} />
        <Route path="repos/:owner/:repo/commits/:sha" element={<CommitPage />} />
        <Route path="repos/:owner/:repo/pulls/new" element={<PullNewPage />} />
        <Route path="repos/:owner/:repo/pulls/:n" element={<PullPage />} />
        <Route path="repos/:owner/:repo/issues/:n" element={<IssuePage />} />
        <Route path="orgs" element={<OrgsPage />} />
        <Route path="orgs/:org" element={<OrgPage />} />
        <Route path="notifications" element={<NotificationsPage />} />
        <Route path="settings" element={<MySettingsPage />} />
        <Route path="ext/dbconfig/locks" element={<DbLocksPage />} />
        {isPortalAdmin(user) && (
          <>
            <Route path="admin/users" element={<UsersPage />} />
            <Route path="admin/orgs" element={<OrgsAdminPage />} />
            <Route path="admin/systems" element={<SystemsAdminPage />} />
            <Route path="admin/site" element={<SiteAdminPage />} />
            <Route path="admin/gitea-server" element={<GiteaServerPage />} />
            <Route path="admin/db-connections" element={<DbConnectionsPage />} />
            <Route path="admin/db-environments" element={<DbEnvironmentsPage />} />
            <Route path="repos/new" element={<RepoNewPage />} />
          </>
        )}
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}
