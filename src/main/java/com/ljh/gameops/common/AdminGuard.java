// 관리자 확인 — API 키를 상수 시간 비교로 대조해 관리자 이름을 돌려준다
package com.ljh.gameops.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@Component
public class AdminGuard {
    /** AI 에이전트 키의 이름(application.yml api-keys). 이 이름으로 들어오면 할 수 있는 일을 줄인다 */
    public static final String AGENT = "ai-agent";

    private final AdminProperties props;
    private final byte[] runnerKey;

    public AdminGuard(AdminProperties props,
                      @Value("${gameops.dev-runner.key:}") String runnerKey,
                      @Value("${gameops.github.token:}") String githubToken) {
        this.props = props;
        String k = runnerKey != null && !runnerKey.isBlank() ? runnerKey
                : githubToken != null && !githubToken.isBlank() ? runnerKeyFrom(githubToken) : null;
        this.runnerKey = k == null ? null : k.getBytes(StandardCharsets.UTF_8);
    }

    /** 개발 AI 러너 전용 키(결정 50): 깃허브 토큰에서 만든다. 러너는 관리자 키 없이 이 키로 일 가져가기와 결과 보내기만 한다.
     *  deploy/dev-runner.sh 와 같은 식: HMAC-SHA256(토큰, "game-ops dev-runner") 의 16진수 */
    public static String runnerKeyFrom(String githubToken) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(githubToken.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal("game-ops dev-runner".getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 러너 키가 맞는지. 관리자 키로는 들어올 수 없고, 러너 키로는 다른 관리자 일을 못 한다 */
    public void requireRunner(String apiKey) {
        if (runnerKey == null || apiKey == null || !MessageDigest.isEqual(apiKey.getBytes(StandardCharsets.UTF_8), runnerKey)) {
            throw new ForbiddenException("개발 AI 러너 키가 필요합니다");
        }
    }

    /** api-keys 는 「이름 → 키」 형태. 맞는 키면 이름을 돌려준다. */
    public String requireAdmin(String apiKey) {
        if (apiKey != null && !apiKey.isBlank()) {
            byte[] given = apiKey.getBytes(StandardCharsets.UTF_8);
            for (Map.Entry<String, String> e : props.apiKeys().entrySet()) {
                if (e.getValue() == null || e.getValue().isBlank()) continue; // 비어 있는 키는 아무도 통과시키지 않는다
                if (MessageDigest.isEqual(given, e.getValue().getBytes(StandardCharsets.UTF_8))) return e.getKey();
            }
        }
        throw new ForbiddenException("관리자 권한이 필요합니다");
    }

    public boolean isSlackAdmin(String slackUserId) {
        return slackUserId != null && props.slackUserIds().contains(slackUserId);
    }
}
