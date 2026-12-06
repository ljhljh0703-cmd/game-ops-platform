// 열쇠 만료 알림(결정 50) — 깃허브 토큰이 30일 안에 끝나면 하루 한 번 슬랙 긴급 채널에 알린다. 끝나면 개발 AI와 「고쳤어요」 처리가 멈춘다
package com.ljh.gameops.ops;

import com.ljh.gameops.ai.ApiQuota;
import com.ljh.gameops.notify.NotificationType;
import com.ljh.gameops.notify.OutboxService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

@Component
public class TokenWatch {
    private final ApiQuota quota;
    private final OutboxService outbox;
    private final Clock clock;

    public TokenWatch(ApiQuota quota, OutboxService outbox, Clock clock) {
        this.quota = quota;
        this.outbox = outbox;
        this.clock = clock;
    }

    /** 알렸으면 true */
    @Scheduled(initialDelay = 600_000, fixedDelay = 6 * 3600_000L)
    public boolean check() {
        OffsetDateTime exp = quota.githubTokenExpires();
        if (exp == null) return false;
        long days = ChronoUnit.DAYS.between(OffsetDateTime.now(clock), exp);
        if (days > 30) return false;
        String text = days < 0
                ? "⚠️ 깃허브 토큰이 끝났어요. 개발 AI와 「고쳤어요」 처리가 멈췄어요. 깃허브 설정 > Fine-grained tokens > Game Ops 에서 다시 만들어 .env 의 GITHUB_TOKEN 에 넣어 주세요."
                : "⏰ 깃허브 토큰이 " + days + "일 뒤(" + exp.toLocalDate() + ") 끝나요. 깃허브 설정 > Fine-grained tokens > Game Ops 에서 기간을 늘리거나 새로 만들어 주세요.";
        return outbox.enqueueOnce(NotificationType.OPS_ALERT, Map.of("text", text), "gh-token-exp:" + LocalDate.now(clock));
    }
}
