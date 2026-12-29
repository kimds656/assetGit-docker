import { describe, expect, it } from 'vitest';
import { nextTrail } from './trail';

describe('nextTrail', () => {
  it('메뉴로 시작 → 링크로 이어짐 → 앞 단계로 돌아가면 잘림', () => {
    let t = nextTrail([], '/admin/systems', { fromMenu: true });
    t = nextTrail(t, '/orgs/testapp', { fromMenu: false });
    expect(t).toEqual(['/admin/systems', '/orgs/testapp']);
    t = nextTrail(t, '/repos/testapp/app', { fromMenu: false });
    t = nextTrail(t, '/admin/systems', { fromMenu: false });
    expect(t).toEqual(['/admin/systems']);
  });
  it('같은 화면의 탭 바뀜은 마지막을 바꿈, 메뉴 이동은 새로 시작, 홈은 비움', () => {
    let t = nextTrail(['/admin/systems', '/orgs/x'], '/orgs/x?tab=teams', { fromMenu: false });
    expect(t).toEqual(['/admin/systems', '/orgs/x?tab=teams']);
    t = nextTrail(t, '/repos', { fromMenu: true });
    expect(t).toEqual(['/repos']);
    expect(nextTrail(t, '/', { fromMenu: false })).toEqual([]);
  });
});
