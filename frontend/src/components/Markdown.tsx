import { useQuery } from '@tanstack/react-query';
import { Spin } from 'antd';

/**
 * Gitea 가 그린 마크다운(HTML). Gitea 가 위험한 태그·속성을 걸러 준 결과만 넣는다.
 * context = "조직/저장소" 면 #12, @사용자 같은 링크도 풀린다.
 */
export default function Markdown({ text, context }: { text?: string | null; context?: string }) {
  const html = useQuery({
    queryKey: ['md', context, text],
    queryFn: async () => {
      const res = await fetch('/api/gitea/markdown', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '') },
        body: JSON.stringify({ Text: text ?? '', Mode: context ? 'gfm' : 'markdown', Context: context ?? '' }),
      });
      if (!res.ok) throw new Error('markdown');
      return res.text();
    },
    enabled: !!text,
    staleTime: 60_000,
  });
  if (!text) return <span style={{ color: '#59636e' }}>No description provided.</span>;
  if (html.isLoading) return <Spin size="small" />;
  if (html.isError) return <pre style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{text}</pre>;
  return <div className="markdown-body" style={{ lineHeight: 1.6 }} dangerouslySetInnerHTML={{ __html: html.data ?? '' }} />;
}
