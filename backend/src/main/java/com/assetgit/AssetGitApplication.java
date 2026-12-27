package com.assetgit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** assetGit 서버 진입점. 패키지 구조는 docs/assetgit_소스아키텍처.md 3장. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AssetGitApplication {
    public static void main(String[] args) {
        SpringApplication.run(AssetGitApplication.class, args);
    }
}
