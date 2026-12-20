package com.assetcms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** asset-cms 서버 진입점. 패키지 구조는 docs/asset-cms_소스아키텍처.md 3장. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AssetCmsApplication {
    public static void main(String[] args) {
        SpringApplication.run(AssetCmsApplication.class, args);
    }
}
