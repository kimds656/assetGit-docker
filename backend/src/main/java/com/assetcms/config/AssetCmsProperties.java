package com.assetcms.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * asset-cms 설정. 비밀값은 값이 아니라 파일 경로로 받는다(secrets/, 권한 600).
 *
 * @param auth    로그인 설정
 * @param webhook 웹훅 서명 비밀값 파일
 */
@ConfigurationProperties(prefix = "asset-cms")
public record AssetCmsProperties(Auth auth, Webhook webhook) {

    /**
     * @param mode     local(개발 전용 계정) / ad(사내 AD LDAPS)
     * @param ad       AD 접속 설정(mode=ad)
     * @param devUsers 개발 전용 가짜 계정(mode=local). 운영에서는 비움
     */
    public record Auth(String mode, Ad ad, List<DevUser> devUsers) {}

    /** @param domain AD 도메인, @param url ldaps://&lt;ad-host&gt;:636, @param rootDn 검색 기준 DN */
    public record Ad(String domain, String url, String rootDn) {}

    /** @param username 로그인 아이디 = Gitea 아이디, @param password 개발용 평문({noop}) */
    public record DevUser(String username, String password, List<String> roles) {}

    public record Webhook(String secretFile) {}
}
