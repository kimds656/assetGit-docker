package com.assetcms.core.gitea;

import com.assetcms.common.ApiException;
import com.assetcms.config.SecretFiles;
import com.assetcms.core.crypto.SecretCipher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Gitea 연동 값을 정한다. 우선순위: 관리자 화면에서 저장한 값(SCM_GITEA_SERVER) → 설정 파일(첫 기동용).
 */
@Service
public class GiteaSettingsService {
    private final GiteaServerMapper mapper;
    private final GiteaBootstrapProperties bootstrap;
    private final SecretCipher cipher;

    public GiteaSettingsService(GiteaServerMapper mapper, GiteaBootstrapProperties bootstrap, SecretCipher cipher) {
        this.mapper = mapper;
        this.bootstrap = bootstrap;
        this.cipher = cipher;
    }

    public GiteaConnection current() {
        GiteaServerRow row = mapper.find();
        if (row != null && row.tokenEnc() != null) {
            return new GiteaConnection(row.baseUrl(), row.gitUrl(), cipher.decrypt(row.tokenEnc()), "DB");
        }
        String token = SecretFiles.read(bootstrap.serviceTokenFile()).orElseThrow(() ->
                new GiteaException(503, "Gitea is not configured. Register it in Admin → Gitea server."));
        if (bootstrap.baseUrl() == null || bootstrap.baseUrl().isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "E_NO_GITEA", "Gitea URL is not set.");
        }
        return new GiteaConnection(bootstrap.baseUrl(), row == null ? null : row.gitUrl(), token, "BOOTSTRAP");
    }

    /** 웹훅 서명 비밀값: DB → 없으면 null(호출하는 쪽이 설정 파일 값을 씀). */
    public String webhookSecretOrNull() {
        GiteaServerRow row = mapper.find();
        return row == null || row.webhookSecretEnc() == null ? null : cipher.decrypt(row.webhookSecretEnc());
    }
}
