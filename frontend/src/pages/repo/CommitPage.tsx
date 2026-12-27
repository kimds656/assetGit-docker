import { useQuery } from '@tanstack/react-query';
import { Alert, Card, Descriptions, Space, Typography } from 'antd';
import { Link, useParams } from 'react-router-dom';
import { api } from '../../api/client';
import DiffView from '../../components/DiffView';
import { fmtTime } from '../../util/format';

interface CommitDetail {
  commit: { sha: string; commit: { message: string; author: { name: string; date: string } }; author?: { login: string }; parents?: { sha: string }[] };
  diff: string;
}

/** SCM-120 커밋 상세·diff. */
export default function CommitPage() {
  const { owner = '', repo = '', sha = '' } = useParams();
  const q = useQuery({ queryKey: ['commit', owner, repo, sha], queryFn: () => api<CommitDetail>(`/repos/${owner}/${repo}/commits/${sha}`) });
  if (q.isError) return <Alert type="error" message={(q.error as Error).message} />;
  const c = q.data?.commit;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Link to={`/repos/${owner}/${repo}?tab=commits`}>← {owner}/{repo} commits</Link>
      <Card loading={q.isLoading} size="small">
        {c && (
          <>
            <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', fontWeight: 500 }}>{c.commit.message}</Typography.Paragraph>
            <Descriptions size="small" column={3}
              items={[
                { label: 'Author', children: c.author?.login ?? c.commit.author.name },
                { label: 'Date', children: fmtTime(c.commit.author.date) },
                { label: 'Commit', children: <Typography.Text code copyable>{c.sha}</Typography.Text> },
              ]}
            />
          </>
        )}
      </Card>
      <DiffView diff={q.data?.diff} />
    </Space>
  );
}
