import { Alert, Avatar, List, Typography } from 'antd';
import { useState } from 'react';
import { enc, useGList } from '../../api/gitea';
import { ago } from '../../util/format';

interface Activity { id: number; op_type: string; act_user: { login: string; avatar_url?: string }; ref_name?: string; content?: string; comment?: { body: string }; created: string; is_private?: boolean }

const OPS: Record<string, string> = {
  create_repo: '저장소를 만들었습니다', rename_repo: '저장소 이름을 바꿨습니다', commit_repo: '커밋을 올렸습니다', push_tag: '태그를 올렸습니다',
  delete_tag: '태그를 지웠습니다', delete_branch: '브랜치를 지웠습니다', create_branch: '브랜치를 만들었습니다', create_issue: '이슈를 열었습니다',
  close_issue: '이슈를 닫았습니다', reopen_issue: '이슈를 다시 열었습니다', comment_issue: '이슈에 댓글을 달았습니다',
  create_pull_request: 'PR 을 열었습니다', close_pull_request: 'PR 을 닫았습니다', reopen_pull_request: 'PR 을 다시 열었습니다',
  merge_pull_request: 'PR 을 병합했습니다', auto_merge_pull_request: 'PR 이 자동 병합됐습니다', comment_pull: 'PR 에 댓글을 달았습니다',
  approve_pull_request: 'PR 을 승인했습니다', reject_pull_request: 'PR 에 변경을 요청했습니다', publish_release: '릴리스를 게시했습니다',
  transfer_repo: '저장소를 옮겼습니다', mirror_sync_push: '미러를 동기화했습니다', pull_review_dismissed: '리뷰를 무효로 했습니다',
  pull_request_ready_for_review: 'PR 을 리뷰 준비로 바꿨습니다',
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
        locale={{ emptyText: '활동이 없습니다' }}
        pagination={{ current: page, pageSize: 30, total: feed.data?.total, onChange: setPage }}
        renderItem={(a) => (
          <List.Item>
            <List.Item.Meta
              avatar={<Avatar src={a.act_user.avatar_url}>{a.act_user.login[0]}</Avatar>}
              title={<span><b>{a.act_user.login}</b> 님이 {OPS[a.op_type] ?? a.op_type} {a.ref_name && <Typography.Text code>{a.ref_name.replace(/^refs\/(heads|tags)\//, '')}</Typography.Text>}</span>}
              description={<>{ago(a.created)}{a.comment?.body && <div style={{ marginTop: 4 }}>{a.comment.body.slice(0, 200)}</div>}</>}
            />
          </List.Item>
        )}
      />
    </>
  );
}

export const repoFeedPath = (owner: string, repo: string) => `/repos/${enc(owner)}/${enc(repo)}`;
