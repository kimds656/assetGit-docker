/** 주소별 화면 이름(위치 표시용). 주소 조각만으로 이름을 알 수 없는 화면이 등록한다(예: /guides/git-clone → git clone). */
const titles = new Map<string, string>();
export const setPageTitles = (entries: Record<string, string>) => { for (const [k, v] of Object.entries(entries)) titles.set(k, v); };
export const pageTitle = (path: string) => titles.get(path);
