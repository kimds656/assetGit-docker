import { Alert, Card, Space, Tag, Typography } from 'antd';

interface Conn { systemId: string; envCode: string; jdbcUrl: string; enabled: boolean }

const ORDER = ['ADMIN', 'WORK', 'DEV', 'CI', 'PROD', 'READONLY'];
const LABEL: Record<string, string> = {
  ADMIN: '관리 계정·개인 스키마', WORK: '공용 작업 스키마', DEV: '개발 DB(기준 스키마)', CI: 'CI 스키마', PROD: '운영 DB', READONLY: '조회용',
};

/** db 도구(Config.serverKey)와 같은 규칙: 매개변수(? ; 뒤)를 뺀 JDBC 주소가 같으면 같은 서버. */
export function serverKey(url: string): string {
  let u = url.trim().toLowerCase();
  for (const ch of ['?', ';']) { const i = u.indexOf(ch); if (i >= 0) u = u.substring(0, i); }
  return u.replace(/\/+$/, '');
}

/**
 * 서버 배치 요약. 배치는 용도별 접속 정보의 JDBC 주소로 정해진다.
 * 개인·공용은 관리 계정과 같은 서버여야 하고(개인이 공용 것을 동의어로 빌려 씀), 개발·CI·운영은 달라도 된다.
 */
export default function ServerPlacement({ conns }: { conns: Conn[] }) {
  const bySystem = new Map<string, Conn[]>();
  for (const c of conns.filter((x) => x.enabled)) bySystem.set(c.systemId, [...(bySystem.get(c.systemId) ?? []), c]);
  if (bySystem.size === 0) return null;
  return (
    <Space direction="vertical" style={{ width: '100%', marginBottom: 16 }}>
      {[...bySystem.entries()].map(([systemId, list]) => {
        const env = new Map(list.map((c) => [c.envCode, serverKey(c.jdbcUrl)]));
        const names = new Map<string, string>();
        for (const e of ORDER) {
          const k = env.get(e);
          if (k && !names.has(k)) names.set(k, `서버 ${String.fromCharCode(65 + names.size)}`);
        }
        const admin = env.get('ADMIN');
        const differs = (e: string) => admin !== undefined && env.get(e) !== undefined && env.get(e) !== admin;
        return (
          <Card key={systemId} size="small" title={`서버 배치 — ${systemId}`}>
            <Space wrap>
              {ORDER.filter((e) => env.has(e)).map((e) => (
                <Tag key={e} color={env.get(e) === admin ? 'blue' : 'default'}>{LABEL[e]}: {names.get(env.get(e)!)}</Tag>
              ))}
            </Space>
            {admin === undefined && (
              <Alert style={{ marginTop: 8 }} type="info" showIcon message="관리 계정 접속이 없어 서버 배치를 판단하지 않습니다." />
            )}
            {differs('WORK') && (
              <Alert style={{ marginTop: 8 }} type="error" showIcon
                message="공용 작업 스키마가 관리 계정과 다른 서버입니다."
                description="개인 스키마는 공용 스키마의 것을 동의어로 빌려 쓰므로, 공용·개인 스키마와 관리 계정은 같은 서버여야 합니다. 같은 서버를 다른 이름(IP·호스트명)으로 적었다면 주소를 똑같이 맞추세요." />
            )}
            {(differs('DEV') || differs('CI')) && (
              <Alert style={{ marginTop: 8 }} type="info" showIcon
                message={`${[differs('DEV') && '개발 DB', differs('CI') && 'CI 스키마'].filter(Boolean).join('·')}가 작업 서버와 다른 서버입니다.`}
                description={'처음 복제·다시 채우기·맞추기는 db 도구가 원본에서 읽어 대상에 넣습니다(같은 서버보다 느림). 이 접속들의 Actions 비밀값을 db-admin 이 읽을 수 있게 반영하세요.'
                  + (differs('DEV') ? ' 운용 데이터 적재(운영 → 개발)는 이 구성에서 아직 준비 중입니다.' : '')} />
            )}
            <Typography.Text type="secondary" style={{ display: 'block', marginTop: 8 }}>
              서버 배치는 용도별 JDBC 주소로 정해집니다(매개변수를 뺀 주소가 같으면 같은 서버).
            </Typography.Text>
          </Card>
        );
      })}
    </Space>
  );
}
