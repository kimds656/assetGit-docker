import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Form, Input, Select, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { api } from '../../api/client';
import { useSession } from '../../store/session';
import { Box, CommandBlock, Label, gh } from '../../theme';

interface SystemView { systemId: string; name: string; giteaOrg: string }
export interface MySchema {
  system: string; schema: string; sourceSchema: string; sharedSchema: string | null;
  dbType: string | null; jdbcUrl: string | null; driverClass: string | null; exists: boolean | null;
}

/** Java properties 값: 역슬래시·줄바꿈만 이스케이프(= · : 는 값 안에서 그대로 읽힌다). */
const prop = (v: string) => v.replace(/\\/g, '\\\\').replace(/\r?\n/g, '\\n');

/** db 도구(~/.assetgit/db.properties): db apply·test --target DB_ME 를 PC 에서 내 개인 스키마 계정으로. */
export function dbToolsFile(s: MySchema, systemId: string, password: string, driverDir: string, portal: string) {
  return [
    `# assetGit personal schema connection — ${s.system} / ${s.schema}`,
    '# Install: Windows %USERPROFILE%\\.assetgit\\db.properties   Linux/macOS ~/.assetgit/db.properties',
    '# Contains your DB password: never commit this file or share it.',
    `DB_ME_JDBC_URL=${prop(s.jdbcUrl ?? '')}`,
    `DB_ME_USER=${s.schema}`,
    `DB_ME_PASSWORD=${password ? prop(password) : '<your personal schema password>'}`,
    `DB_ME_SCHEMA_MAP=${s.sourceSchema}=${s.schema}`,
    `DB_DRIVER_DIR=${prop(driverDir)}`,
    '# Lock check (optional): token from assetGit → Settings → Access tokens',
    `ASSETGIT_URL=${portal}`,
    `ASSETGIT_SYSTEM=${systemId}`,
    '# ASSETGIT_TOKEN=<your token>',
    '',
  ].join('\n');
}

/** 로컬 웹(Spring Boot 프로파일 local-tibero): spring.datasource.* */
export function springFile(s: MySchema, password: string) {
  return [
    `# assetGit personal schema connection — ${s.system} / ${s.schema}`,
    '# Put next to application.properties (e.g. src/main/resources/application-local-tibero.properties, git-ignored)',
    '# and run with --spring.profiles.active=local-tibero. Contains your DB password: never commit this file.',
    `spring.datasource.url=${prop(s.jdbcUrl ?? '')}`,
    `spring.datasource.username=${s.schema}`,
    `spring.datasource.password=${password ? prop(password) : '<your personal schema password>'}`,
    ...(s.driverClass ? [`spring.datasource.driver-class-name=${s.driverClass}`] : []),
    '',
  ].join('\n');
}

function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/**
 * 설정 → DB connection: 내 개인 스키마 접속 파일을 내려받아 PC 에 설치.
 * 비밀번호는 서버로 보내지도, 남기지도 않는다(입력한 값으로 브라우저가 파일만 만든다).
 */
export default function MyDbConnection() {
  const sessionSystem = useSession((s) => s.systemId);
  const systems = useQuery({ queryKey: ['systems'], queryFn: () => api<SystemView[]>('/systems') });
  const [systemId, setSystemId] = useState<string | null>(sessionSystem);
  useEffect(() => { if (!systemId && systems.data?.length) setSystemId(systems.data[0].systemId); }, [systemId, systems.data]);
  const mine = useQuery({
    queryKey: ['my-schema', systemId],
    queryFn: () => api<MySchema>(`/ext/dbconfig/${systemId}/my-schema`),
    enabled: !!systemId,
  });
  const [password, setPassword] = useState('');
  const [driverDir, setDriverDir] = useState('C:/jdbc');
  const s = mine.data;
  const ready = !!s?.jdbcUrl;

  return (
    <Box title="DB connection (personal schema)"
      extra={<Select size="small" style={{ width: 220 }} value={systemId ?? undefined} onChange={setSystemId} loading={systems.isLoading}
        options={(systems.data ?? []).map((x) => ({ value: x.systemId, label: `${x.giteaOrg} — ${x.name}` }))} />}>
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        Your personal schema is a full copy of the shared work schema's structure. Download the connection files and install them on your PC:
        the local web app and the db tool then work against your own schema only. The password you type here is not sent to the server;
        it is only written into the downloaded files.
      </Typography.Paragraph>
      {mine.isError && <Alert type="error" showIcon message={(mine.error as Error).message} style={{ marginBottom: 12 }} />}
      {s && (
        <Space direction="vertical" style={{ width: '100%' }} size="middle">
          <Space wrap>
            <span>Schema <Typography.Text code style={{ fontFamily: gh.mono }}>{s.schema}</Typography.Text></span>
            {s.exists === true && <Label color={gh.success}>Created</Label>}
            {s.exists === false && <Label color={gh.attention}>Not created yet</Label>}
            {s.dbType && <span>{s.dbType}</span>}
            {s.sharedSchema && <Typography.Text type="secondary">Test data source (SELECT only): <Typography.Text code>{s.sharedSchema}</Typography.Text></Typography.Text>}
          </Space>
          {s.exists === false && (
            <Alert type="warning" showIcon message="Your personal schema doesn't exist yet"
              description="Ask an administrator for a personal schema (Administration → DB environments → Request personal schema). You can still download the files now." />
          )}
          {!ready && (
            <Alert type="warning" showIcon message="The shared work schema (WORK) connection isn't registered for this system, so the server address is unknown. Ask an administrator." />
          )}
          <Form layout="vertical" style={{ maxWidth: 520 }}>
            <Form.Item label="Personal schema password (optional)" extra="Leave empty to get a placeholder you fill in yourself. Change the initial password first: ALTER USER … IDENTIFIED BY …">
              <Input.Password autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
            </Form.Item>
            <Form.Item label="JDBC driver folder on your PC" extra="Folder that holds the Tibero/Oracle JDBC jar (used by the db tool).">
              <Input style={{ fontFamily: gh.mono }} value={driverDir} onChange={(e) => setDriverDir(e.target.value)} />
            </Form.Item>
          </Form>
          <Space wrap>
            <Button type="primary" disabled={!ready} onClick={() => download('db.properties', dbToolsFile(s, systemId!, password, driverDir, window.location.origin))}>
              Download db.properties (db tool)
            </Button>
            <Button disabled={!ready} onClick={() => download('application-local-tibero.properties', springFile(s, password))}>
              Download application-local-tibero.properties (local web)
            </Button>
          </Space>
          <CommandBlock lines={[
            '# Windows (PowerShell): install the db tool file',
            'New-Item -ItemType Directory -Force "$env:USERPROFILE\\.assetgit" | Out-Null',
            'Move-Item "$env:USERPROFILE\\Downloads\\db.properties" "$env:USERPROFILE\\.assetgit\\db.properties" -Force',
            '# Check: apply your branch to your personal schema (dry run)',
            'java -jar db-tools.jar apply --target DB_ME --dry-run',
            `# Load test data you need (SELECT only on the shared schema), e.g.`,
            `# INSERT INTO T (C1, C2) SELECT C1, C2 FROM ${s.sharedSchema ?? '<WORK>'}.T WHERE …;`,
          ]} />
        </Space>
      )}
    </Box>
  );
}
