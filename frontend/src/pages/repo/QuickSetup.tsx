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
      <Box title="Quick setup — if you've done this kind of thing before">
        <Space wrap style={{ marginBottom: 12 }}>
          <Radio.Group size="small" value={proto} onChange={(e) => setProto(e.target.value)} optionType="button"
            options={[{ value: 'https', label: 'HTTPS' }, { value: 'ssh', label: 'SSH', disabled: !props.sshUrl }]} />
          <Typography.Text copyable={{ text: url }} style={{ fontFamily: gh.mono, fontSize: 13, padding: '3px 8px', border: `1px solid ${gh.border}`, borderRadius: 6 }}>{url}</Typography.Text>
        </Space>
        <Typography.Paragraph type="secondary" style={{ margin: 0 }}>
          Get started by <a onClick={upload}>uploading files or a zip</a>, or push the source from your PC with the commands below. When asked for a password, use your <b>git token</b> (personal access token).
          <br />Remove secrets such as .env and key files before pushing, and create a <Typography.Text code>.gitignore</Typography.Text> first.
        </Typography.Paragraph>
      </Box>

      <div>
        <Typography.Title level={5}>…or create a new repository on the command line (initial source, no history)</Typography.Title>
        <CommandBlock lines={[
          'cd <source folder>',
          `git init -b ${b}`,
          'git add .',
          'git commit -m "Initial source: <origin, as-of date>"',
          `git remote add origin ${url}`,
          `git push -u origin ${b}`,
        ]} />
      </div>

      <div>
        <Typography.Title level={5}>…or push an existing repository from the command line (e.g. from GitHub)</Typography.Title>
        <CommandBlock lines={[
          `git remote add asset-cms ${url}`,
          'git push asset-cms --all',
          'git push asset-cms --tags',
        ]} />
        <Typography.Text type="secondary">All branches, tags and history are moved. To rename the remote to origin: <Typography.Text code>git remote rename origin github && git remote rename asset-cms origin</Typography.Text></Typography.Text>
      </div>

      <div>
        <Typography.Title level={5}>…or upload files or an archive</Typography.Title>
        <Typography.Paragraph type="secondary">
          Upload a whole folder or a single zip and the server extracts it and commits it to <b>{b}</b>. Large uploads are split into several commits of about 24MB each. Korean file names (Windows zip archives) are supported.
        </Typography.Paragraph>
        <GreenButton onClick={upload}>Upload files</GreenButton>
      </div>

      <Box title="After pushing">
        <ol style={{ margin: 0, paddingLeft: 20, lineHeight: 1.9 }}>
          <li>Check on the Code tab that the initial source is on {b}</li>
          <li>
            Settings tab → <b>Finish initial setup</b>: creates dev from {b}, sets the default branch to dev, and adds dev and main protection rules.
            {props.isAdmin ? '' : ' (done by a portal admin)'}
          </li>
          <li>From then on, changes go only through a feature/ branch → pull request → approval → merge.</li>
        </ol>
        {props.isAdmin && <Button style={{ marginTop: 12 }} onClick={() => nav(`/repos/${props.owner}/${props.repo}?tab=settings`)}>Go to Settings</Button>}
      </Box>
    </Space>
  );
}
