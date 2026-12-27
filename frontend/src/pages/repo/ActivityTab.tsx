import { Alert, Avatar, List, Typography } from 'antd';
import { useState } from 'react';
import { enc, useGList } from '../../api/gitea';
import { ago } from '../../util/format';

interface Activity { id: number; op_type: string; act_user: { login: string; avatar_url?: string }; ref_name?: string; content?: string; comment?: { body: string }; created: string; is_private?: boolean }

const OPS: Record<string, string> = {
  create_repo: 'created the repository', rename_repo: 'renamed the repository', commit_repo: 'pushed commits to', push_tag: 'pushed tag',
  delete_tag: 'deleted tag', delete_branch: 'deleted branch', create_branch: 'created branch', create_issue: 'opened an issue',
  close_issue: 'closed an issue', reopen_issue: 'reopened an issue', comment_issue: 'commented on an issue',
  create_pull_request: 'opened a pull request', close_pull_request: 'closed a pull request', reopen_pull_request: 'reopened a pull request',
  merge_pull_request: 'merged a pull request', auto_merge_pull_request: 'auto-merged a pull request', comment_pull: 'commented on a pull request',
  approve_pull_request: 'approved a pull request', reject_pull_request: 'requested changes on a pull request', publish_release: 'published a release',
  transfer_repo: 'transferred the repository', mirror_sync_push: 'synced the mirror', pull_review_dismissed: 'dismissed a review',
  pull_request_ready_for_review: 'marked a pull request as ready for review',
};

/** 활동(GitHub Activity): 저장소·조직·사용자의 활동 기록. path = .../activities/feeds 를 가진 Gitea 경로. */
export default function ActivityTab({ path }: { path: string }) {
  const [page, setPage] = useState(1);
  const feed = useGList<Activity>(`${path}/activities/feeds?page=${page}&limit=30`);
  return (
    <>
      {feed.isError && <Alert type="error" message={(feed.error as Error).message} />}
      <List
        loading={feed.isLoading}
        dataSource={feed.data?.items}
        locale={{ emptyText: 'No activity yet' }}
        pagination={{ current: page, pageSize: 30, total: feed.data?.total, onChange: setPage }}
        renderItem={(a) => (
          <List.Item>
            <List.Item.Meta
              avatar={<Avatar src={a.act_user.avatar_url}>{a.act_user.login[0]}</Avatar>}
              title={<span><b>{a.act_user.login}</b> {OPS[a.op_type] ?? a.op_type} {a.ref_name && <Typography.Text code>{a.ref_name.replace(/^refs\/(heads|tags)\//, '')}</Typography.Text>}</span>}
              description={<>{ago(a.created)}{a.comment?.body && <div style={{ marginTop: 4 }}>{a.comment.body.slice(0, 200)}</div>}</>}
            />
          </List.Item>
        )}
      />
    </>
  );
}

export const repoFeedPath = (owner: string, repo: string) => `/repos/${enc(owner)}/${enc(repo)}`;
