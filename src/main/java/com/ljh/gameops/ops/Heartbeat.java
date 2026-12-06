// 바깥 감시 신호(결정 50) — 맥이 꺼지면 봇과 경보가 같이 죽어 아무도 모른다. 5분마다 바깥 감시 주소(Healthchecks.io 같은 곳)에
// 「살아 있어요」를 보내고, 끊기면 그쪽이 폰으로 알린다. .env 에 HEARTBEAT_URL 이 없으면 쉰다
package com.ljh.gameops.ops;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class Heartbeat {
    private static final Logger log = LoggerFactory.getLogger(Heartbeat.class);
    private final String url;
    private final RestClient client = RestClient.create();

    public Heartbeat(@Value("${gameops.ops.heartbeat-url:}") String url) {
        this.url = url == null ? "" : url.strip();
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 300_000)
    public void beat() {
        if (url.isEmpty() || !url.startsWith("https://")) return;
        try {
            client.get().uri(url).retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            log.debug("감시 신호 실패: {}", e.getMessage());
        }
    }
}
