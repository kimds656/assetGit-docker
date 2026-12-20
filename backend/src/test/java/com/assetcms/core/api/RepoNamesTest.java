package com.assetcms.core.api;

import com.assetcms.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RepoNamesTest {
    @Test
    void 정상_값은_통과() {
        RepoNames.check("icam", "icam-web");
        assertThat(RepoNames.path("db/objects/ICAM/procedure/한글.sql")).isEqualTo("db/objects/ICAM/procedure/한글.sql");
        assertThat(RepoNames.path(null)).isEmpty();
        assertThat(RepoNames.ref("feature/12-x")).isEqualTo("feature/12-x");
    }

    @Test
    void 경로를_벗어나거나_템플릿_기호가_있으면_거절() {
        assertThatThrownBy(() -> RepoNames.check("icam", "..")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.check("icam/x", "a")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.path("db/../../etc")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.path("a/{x}")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.path("a?b=1")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.ref("../main")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.sha("zz")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> RepoNames.org("a b")).isInstanceOf(ApiException.class);
    }
}
