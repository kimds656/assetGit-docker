package com.assetgit.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.ldap.authentication.ad.ActiveDirectoryLdapAuthenticationProvider;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.util.List;

/**
 * 로그인 수단. assetgit.auth.mode 로 하나만 켠다.
 * - local: 개발 PC 전용 가짜 계정
 * - ad   : 사내 AD(LDAPS). 협력사·비상 관리자 자체 계정(TOTP)은 다음 차수
 */
@Configuration
public class AuthProvidersConfig {

    @Bean
    @ConditionalOnProperty(name = "assetgit.auth.mode", havingValue = "local")
    AuthenticationProvider devUserProvider(AssetGitProperties props) {
        var users = props.auth().devUsers() == null ? List.<AssetGitProperties.DevUser>of() : props.auth().devUsers();
        var manager = new InMemoryUserDetailsManager();
        for (var u : users) {
            manager.createUser(User.withUsername(u.username())
                    .password(u.password())
                    .roles(u.roles() == null ? new String[0] : u.roles().toArray(String[]::new))
                    .build());
        }
        var provider = new DaoAuthenticationProvider(PasswordEncoderFactories.createDelegatingPasswordEncoder());
        provider.setUserDetailsService(manager);
        return provider;
    }

    /**
     * 자체 계정(관리 → 사용자에서 source=LOCAL 로 만든 사람, 예: 협력사). assetgit.auth.local-accounts=true 일 때만.
     * 운영에서 켜려면 TOTP(2단계 인증)를 먼저 붙인다(설계서 D4 다음 차수).
     */
    @Bean
    @ConditionalOnProperty(name = "assetgit.auth.local-accounts", havingValue = "true")
    AuthenticationProvider localAccountProvider(com.assetgit.core.admin.UserAdminMapper users) {
        var provider = new DaoAuthenticationProvider(PasswordEncoderFactories.createDelegatingPasswordEncoder());
        provider.setUserDetailsService(login -> {
            String hash = users.localPasswordHash(login);
            if (hash == null) throw new org.springframework.security.core.userdetails.UsernameNotFoundException(login);
            return User.withUsername(login).password(hash).roles().build();
        });
        return provider;
    }

    @Bean
    @ConditionalOnProperty(name = "assetgit.auth.mode", havingValue = "ad")
    AuthenticationProvider adProvider(AssetGitProperties props) {
        var ad = props.auth().ad();
        var provider = new ActiveDirectoryLdapAuthenticationProvider(ad.domain(), ad.url(), ad.rootDn());
        provider.setConvertSubErrorCodesToExceptions(true);
        provider.setUseAuthenticationRequestCredentials(true);
        return provider;
    }
}
