package com.assetcms.core.gitea;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 첫 기동용 Gitea 연동 값. 관리자 화면(SCM-960)에서 저장하면 플랫폼 DB 값이 우선한다.
 *
 * @param baseUrl          예: http://gitea:3000 (같은 Docker 네트워크)
 * @param serviceTokenFile 서비스 계정 토큰 파일(secrets/gitea_service_token)
 */
@ConfigurationProperties(prefix = "asset-cms.gitea")
public record GiteaBootstrapProperties(String baseUrl, String serviceTokenFile) {}
