import { Alert, Avatar, Space, Table, Tag, Typography } from 'antd';
import { useNavigate } from 'react-router-dom';
import { useG } from '../../api/gitea';
import { gh } from '../../theme';

interface Org { id: number; username: string; full_name: string; description: string; visibility: string; avatar_url?: string }

/** 내가 속한 조직(시스템). 조직 화면에서 구성원·팀·프로젝트·패키지를 본다. */
export default function OrgsPage() {
  const orgs = useG<Org[]>('/user/orgs?limit=100');
  const nav = useNavigate();
  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Typography.Title level={4} style={{ margin: 0 }}>조직</Typography.Title>
      {orgs.isError && <Alert type="error" message={(orgs.error as Error).message} />}
      <Table<Org> rowKey="id" loading={orgs.isLoading} dataSource={orgs.data} pagination={false} locale={{ emptyText: '속한 조직이 없습니다' }}
        onRow={(o) => ({ onClick: () => nav(`/orgs/${o.username}`), style: { cursor: 'pointer' } })}
        columns={[
          { title: '조직', render: (_, o) => <Space><Avatar shape="square" src={o.avatar_url}>{o.username[0]}</Avatar><b>{o.username}</b><span style={{ color: gh.muted }}>{o.full_name}</span></Space> },
          { title: '설명', dataIndex: 'description' },
          { title: '공개', width: 90, render: (_, o) => <Tag>{o.visibility === 'private' ? '비공개' : o.visibility === 'limited' ? '사내' : '공개'}</Tag> },
        ]} />
    </Space>
  );
}
