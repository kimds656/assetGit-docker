import { Button, Radio, Space, Typography } from 'antd';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Box, CommandBlock, GreenButton, gh } from '../../theme';

/** 빈 저장소 안내(GitHub "Quick setup"): 최초 원본을 git push 또는 파일·압축 올리기로 main 에 넣는다. */
export default function QuickSetup(props: { owner: string; repo: string; cloneUrl: string; sshUrl?: string; defaultBranch: string; isAdmin: boolean }) {
  const [proto, setProto] = useState<'https' | 'ssh'>('https');
  const url = proto === 'ssh' && props.sshUrl ? props.sshUrl : props.cloneUrl;
  const nav = useNavigate();
  const b = props.defaultBranch || 'main';
  const upload = () => nav(`/repos/${props.owner}/${props.repo}/upload`);

  return (
    <Space direction="vertical" size="large" style={{ width: '100%' }}>
      <Box title="빠른 설정 — 최초 원본 올리기">
        <Space wrap style={{ marginBottom: 12 }}>
          <Radio.Group size="small" value={proto} onChange={(e) => setProto(e.target.value)} optionType="button"
            options={[{ value: 'https', label: 'HTTPS' }, { value: 'ssh', label: 'SSH', disabled: !props.sshUrl }]} />
          <Typography.Text copyable={{ text: url }} style={{ fontFamily: gh.mono, fontSize: 13, padding: '3px 8px', border: `1px solid ${gh.border}`, borderRadius: 6 }}>{url}</Typography.Text>
        </Space>
        <Typography.Paragraph type="secondary" style={{ margin: 0 }}>
          <a onClick={upload}>파일이나 zip 을 올려</a> 시작하거나, 아래 명령으로 개발 PC 의 원본을 push 하세요. 비밀번호 자리에는 본인의 <b>git 토큰</b>(개인 액세스 토큰)을 넣습니다.
          <br />.env·키 파일 같은 비밀값은 올리기 전에 빼고, <Typography.Text code>.gitignore</Typography.Text> 를 먼저 만드세요.
        </Typography.Paragraph>
      </Box>

      <div>
        <Typography.Title level={5}>…이력이 없는 원본 폴더를 처음 올릴 때 (최초 원본)</Typography.Title>
        <CommandBlock lines={[
          'cd <원본 폴더>',
          `git init -b ${b}`,
          'git add .',
          'git commit -m "최초 원본: <출처·기준일>"',
          `git remote add origin ${url}`,
          `git push -u origin ${b}`,
        ]} />
      </div>

      <div>
        <Typography.Title level={5}>…이미 git 이력이 있는 저장소를 옮겨 올 때 (GitHub 등에서)</Typography.Title>
        <CommandBlock lines={[
          `git remote add asset-cms ${url}`,
          'git push asset-cms --all',
          'git push asset-cms --tags',
        ]} />
        <Typography.Text type="secondary">브랜치·태그·이력이 모두 옮겨집니다. 원격 이름을 origin 으로 바꾸려면 <Typography.Text code>git remote rename origin github && git remote rename asset-cms origin</Typography.Text></Typography.Text>
      </div>

      <div>
        <Typography.Title level={5}>…파일·압축으로 올릴 때</Typography.Title>
        <Typography.Paragraph type="secondary">
          폴더째 또는 zip 하나를 올리면 서버가 풀어서 <b>{b}</b> 에 커밋합니다. 크면 약 24MB 씩 여러 커밋으로 나눕니다. 한글 파일 이름(Windows 압축)도 됩니다.
        </Typography.Paragraph>
        <GreenButton onClick={upload}>파일 올리기</GreenButton>
      </div>

      <Box title="올린 다음">
        <ol style={{ margin: 0, paddingLeft: 20, lineHeight: 1.9 }}>
          <li>{b} 에 최초 원본이 들어갔는지 코드 탭에서 확인</li>
          <li>
            설정 탭 → <b>초기 설정 마무리</b>: {b} 에서 dev 를 만들고, 기본 브랜치를 dev 로 바꾸고, dev·main 보호 규칙을 겁니다.
            {props.isAdmin ? '' : ' (포털 관리자가 합니다)'}
          </li>
          <li>그 뒤로는 feature/ 브랜치 → PR → 승인 → 병합으로만 바꿉니다.</li>
        </ol>
        {props.isAdmin && <Button style={{ marginTop: 12 }} onClick={() => nav(`/repos/${props.owner}/${props.repo}?tab=settings`)}>설정 탭으로</Button>}
      </Box>
    </Space>
  );
}
