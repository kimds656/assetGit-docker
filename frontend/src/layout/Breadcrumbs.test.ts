import { describe, expect, it } from 'vitest';
import { crumbsFor, crumbsFromTrail } from './Breadcrumbs';

const labels = (p: string) => crumbsFor(p).map((c) => c.label);

describe('crumbsFor', () => {
  it('관리 화면: 묶음 이름 없이 메뉴 이름', () => {
    expect(labels('/admin/systems')).toEqual(['Home', 'Target systems']);
    expect(labels('/admin/orgs')).toEqual(['Home', 'Manage organizations']);
  });
  it('지나온 경로: Target systems → testapp', () => {
    const c = crumbsFromTrail(['/admin/systems', '/orgs/testapp'], '/orgs/testapp', { '/admin/systems': 'Target systems' });
    expect(c.map((x) => x.label)).toEqual(['Home', 'Target systems', 'testapp']);
    expect(c[1].to).toBe('/admin/systems');
  });
  it('조직·저장소 세부', () => {
    expect(labels('/orgs/icam')).toEqual(['Home', 'Organizations', 'icam']);
    expect(labels('/repos/icam/app/pulls/3')).toEqual(['Home', 'Repositories', 'icam', 'app', 'Pull requests', '#3']);
    expect(crumbsFor('/repos/icam/app/pulls/3')[2].to).toBe('/orgs/icam');
  });
});
