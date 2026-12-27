import { Alert, Card, Space, Tag, Typography } from 'antd';

interface Conn { systemId: string; envCode: string; jdbcUrl: string; enabled: boolean }

const ORDER = ['ADMIN', 'WORK', 'DEV', 'CI', 'PROD', 'READONLY'];
const LABEL: Record<string, string> = {
  ADMIN: 'Admin account & personal schemas', WORK: 'Shared work schema', DEV: 'Development DB (base schema)', CI: 'CI schema', PROD: 'Production DB', READONLY: 'Read-only',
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
          if (k && !names.has(k)) names.set(k, `Server ${String.fromCharCode(65 + names.size)}`);
        }
        const admin = env.get('ADMIN');
        const differs = (e: string) => admin !== undefined && env.get(e) !== undefined && env.get(e) !== admin;
        return (
          <Card key={systemId} size="small" title={`Server placement — ${systemId}`}>
            <Space wrap>
              {ORDER.filter((e) => env.has(e)).map((e) => (
                <Tag key={e} color={env.get(e) === admin ? 'blue' : 'default'}>{LABEL[e]}: {names.get(env.get(e)!)}</Tag>
              ))}
            </Space>
            {admin === undefined && (
              <Alert style={{ marginTop: 8 }} type="info" showIcon message="No admin account connection, so server placement is not evaluated." />
            )}
            {differs('WORK') && (
              <Alert style={{ marginTop: 8 }} type="error" showIcon
                message="The shared work schema is on a different server from the admin account."
                description="Personal schemas use shared schema objects through synonyms, so the shared and personal schemas and the admin account must be on the same server. If the same server is written with different names (IP vs. hostname), make the URLs identical." />
            )}
            {(differs('DEV') || differs('CI')) && (
              <Alert style={{ marginTop: 8 }} type="info" showIcon
                message={`On a different server from the work server: ${[differs('DEV') && 'development DB', differs('CI') && 'CI schema'].filter(Boolean).join(', ')}.`}
                description={'Initial clone, rebuild and sync are done by the db tool reading from the source and writing to the target (slower than on the same server). Sync the Actions secrets for these connections so db-admin can read them.'
                  + (differs('DEV') ? ' Production data load (production → development) is not yet supported in this setup.' : '')} />
            )}
            <Typography.Text type="secondary" style={{ display: 'block', marginTop: 8 }}>
              Server placement is determined by each purpose's JDBC URL (same URL without parameters = same server).
            </Typography.Text>
          </Card>
        );
      })}
    </Space>
  );
}
