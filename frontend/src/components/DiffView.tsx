import type { CSSProperties } from 'react';
import { Collapse, Empty, Tag } from 'antd';

interface FileDiff {
  path: string;
  lines: string[];
  added: number;
  removed: number;
}

/** 통합 diff 글자를 파일별로 나눈다(diff --git 기준). */
export function splitDiff(text: string): FileDiff[] {
  const files: FileDiff[] = [];
  let cur: FileDiff | null = null;
  for (const line of text.split('\n')) {
    if (line.startsWith('diff --git ')) {
      const m = /^diff --git a\/(.+?) b\/(.+)$/.exec(line);
      cur = { path: m ? m[2] : line.slice(11), lines: [], added: 0, removed: 0 };
      files.push(cur);
      continue;
    }
    if (!cur) continue;
    if (line.startsWith('+++') || line.startsWith('---') || line.startsWith('index ')) continue;
    if (line.startsWith('+')) cur.added++;
    else if (line.startsWith('-')) cur.removed++;
    cur.lines.push(line);
  }
  return files;
}

const lineStyle = (l: string): CSSProperties => {
  if (l.startsWith('@@')) return { background: '#f0f5ff', color: '#555' };
  if (l.startsWith('+')) return { background: '#e6ffec' };
  if (l.startsWith('-')) return { background: '#ffebe9' };
  return {};
};

/** 파일별 접기 + 줄 색. 공백은 그대로 보인다(DB 원문은 줄 끝 공백도 의미가 있다). */
export default function DiffView({ diff }: { diff?: string }) {
  const files = splitDiff(diff ?? '');
  if (files.length === 0) return <Empty description="바뀐 내용이 없습니다" />;
  return (
    <Collapse
      defaultActiveKey={files.length <= 10 ? files.map((f) => f.path) : []}
      items={files.map((f) => ({
        key: f.path,
        label: (
          <span>
            {f.path} <Tag color="green">+{f.added}</Tag>
            <Tag color="red">-{f.removed}</Tag>
          </span>
        ),
        children: (
          <pre style={{ margin: 0, fontSize: 12, overflowX: 'auto' }}>
            {f.lines.map((l, i) => (
              <div key={i} style={lineStyle(l)}>
                {l || ' '}
              </div>
            ))}
          </pre>
        ),
      }))}
    />
  );
}
