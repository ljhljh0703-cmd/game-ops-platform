// 깃허브 토큰 만료 알림 — 머리글 두 모양을 읽고, 30일 안이면 하루 한 번 알린다
package com.ljh.gameops.ops;

import com.ljh.gameops.ai.ApiQuota;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class TokenWatchTest {
    @Test
    void 만료_머리글_읽기() {
        ApiQuota q = new ApiQuota();
        HttpHeaders h = new HttpHeaders();
        h.add("github-authentication-token-expiration", "2027-01-19 09:00:00 +0900");
        q.updateGitHub(h);
        assertThat(q.githubTokenExpires()).isEqualTo(OffsetDateTime.parse("2027-01-19T09:00:00+09:00"));
        h.set("github-authentication-token-expiration", "2027-01-19 00:00:00 UTC");
        q.updateGitHub(h);
        assertThat(q.githubTokenExpires().toInstant()).isEqualTo(OffsetDateTime.parse("2027-01-19T00:00:00Z").toInstant());
    }
}
