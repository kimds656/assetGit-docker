import { describe, expect, it } from 'vitest';
import { crumbsFor } from './Breadcrumbs';

const labels = (p: string) => crumbsFor(p).map((c) => c.label);

describe('crumbsFor', () => {
  it('관리 화면: Administration 은 화면이 없는 묶음', () => {
    expect(labels('/admin/systems')).toEqual(['Home', 'Administration', 'Target systems']);
    expect(crumbsFor('/admin/systems')[1].to).toBeUndefined();
    expect(labels('/admin/orgs')).toEqual(['Home', 'Administration', 'Manage organizations']);
  });
  it('조직·저장소 세부', () => {
    expect(labels('/orgs/icam')).toEqual(['Home', 'Organizations', 'icam']);
    expect(labels('/repos/icam/app/pulls/3')).toEqual(['Home', 'Repositories', 'icam', 'app', 'Pull requests', '#3']);
    expect(crumbsFor('/repos/icam/app/pulls/3')[2].to).toBe('/orgs/icam');
  });
});
