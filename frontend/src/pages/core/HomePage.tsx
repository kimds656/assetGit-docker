import { Card, Typography } from 'antd';
import { useSession } from '../../store/session';

/** SCM-010 홈(내 작업). 리뷰 요청·내 PR·실패한 실행은 1차 구현에서 채운다. */
export default function HomePage() {
  const user = useSession((s) => s.user);
  return (
    <Card title="내 작업">
      <Typography.Paragraph>
        {user?.displayName ?? user?.loginName}님, 리뷰 요청·내 PR·담당 이슈·실패한 실행이 여기에 모입니다.
      </Typography.Paragraph>
    </Card>
  );
}
