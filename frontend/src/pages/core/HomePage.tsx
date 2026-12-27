import { Card, Typography } from 'antd';
import { useSession } from '../../store/session';

/** SCM-010 홈(내 작업). 리뷰 요청·내 PR·실패한 실행은 1차 구현에서 채운다. */
export default function HomePage() {
  const user = useSession((s) => s.user);
  return (
    <Card title="My work">
      <Typography.Paragraph>
        Hi {user?.displayName ?? user?.loginName}, your review requests, pull requests, assigned issues and failed runs are collected here.
      </Typography.Paragraph>
    </Card>
  );
}
