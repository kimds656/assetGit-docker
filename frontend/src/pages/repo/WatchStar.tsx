import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Space } from 'antd';
import { ApiError } from '../../api/client';
import { enc, g } from '../../api/gitea';

/** 지켜보기(알림 받기)·별표(GitHub Watch·Star). */
export default function WatchStar({ owner, repo, stars, watchers }: { owner: string; repo: string; stars?: number; watchers?: number }) {
  const base = `/repos/${enc(owner)}/${enc(repo)}`;
  const qc = useQueryClient();
  const sub = useQuery({ queryKey: ['watch', base], queryFn: () => g.get<{ subscribed: boolean }>(`${base}/subscription`).catch((e: ApiError) => (e.status === 404 ? { subscribed: false } : Promise.reject(e))) });
  const star = useQuery({ queryKey: ['star', base], queryFn: () => g.get<void>(`/user/starred/${enc(owner)}/${enc(repo)}`).then(() => true, (e: ApiError) => (e.status === 404 ? false : Promise.reject(e))) });
  const refresh = () => { qc.invalidateQueries({ queryKey: ['watch', base] }); qc.invalidateQueries({ queryKey: ['star', base] }); qc.invalidateQueries({ queryKey: ['repo', owner, repo] }); };
  const watch = useMutation({ mutationFn: () => (sub.data?.subscribed ? g.del(`${base}/subscription`) : g.put(`${base}/subscription`)), onSuccess: refresh });
  const starM = useMutation({ mutationFn: () => (star.data ? g.del(`/user/starred/${enc(owner)}/${enc(repo)}`) : g.put(`/user/starred/${enc(owner)}/${enc(repo)}`)), onSuccess: refresh });
  return (
    <Space size={4}>
      <Button size="small" loading={watch.isPending} onClick={() => watch.mutate()}>{sub.data?.subscribed ? 'Unwatch' : 'Watch'} {watchers ?? ''}</Button>
      <Button size="small" loading={starM.isPending} onClick={() => starM.mutate()}>{star.data ? '★ Unstar' : '☆ Star'} {stars ?? ''}</Button>
    </Space>
  );
}
