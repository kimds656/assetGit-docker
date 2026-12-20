package com.assetcms.core.gitea;

/**
 * 지금 쓰는 Gitea 연동 값.
 *
 * @param baseUrl  asset-cms 서버가 API를 부르는 주소(내부)
 * @param gitUrl   개발 PC가 git clone 에 쓰는 주소(화면의 "복제 주소 복사")
 * @param token    서비스 계정 토큰(평문, 메모리에서만)
 * @param source   DB(관리자 화면) / BOOTSTRAP(설정 파일)
 */
public record GiteaConnection(String baseUrl, String gitUrl, String token, String source) {
    @Override
    public String toString() {
        return "GiteaConnection[baseUrl=" + baseUrl + ", gitUrl=" + gitUrl + ", source=" + source + ", token=***]";
    }
}
