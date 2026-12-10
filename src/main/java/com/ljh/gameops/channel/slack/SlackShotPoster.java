// 제보 그림을 슬랙 카드 댓글로 — 카드에는 「스크린샷 n장」만 적히고 디스코드 첨부 주소는 하루쯤 지나면 닫힌다.
// 1분마다 최근 이틀 안에 올린 이슈 카드를 보고, 아직 안 올린 디스코드 그림을 받아 그 카드 댓글에 파일로 올린다(합쳐진 제보의 그림도).
package com.ljh.gameops.channel.slack;

import com.ljh.gameops.notify.IssueCardFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class SlackShotPoster {
    private static final Logger log = LoggerFactory.getLogger(SlackShotPoster.class);
    static final int MAX_BYTES = 10 * 1024 * 1024;
    static final int MAX_PER_ISSUE = 6;

    /** 그림 받기. 시험에서는 바꿔 끼운다 */
    interface Fetcher { byte[] get(String url) throws Exception; }

    private final JdbcTemplate jdbc;
    private final IssueCardFactory cards;
    private final SlackWebApi web;
    Fetcher fetcher = SlackShotPoster::download;

    public SlackShotPoster(JdbcTemplate jdbc, IssueCardFactory cards, SlackWebApi web) {
        this.jdbc = jdbc;
        this.cards = cards;
        this.web = web;
    }

    /** 디스코드가 올려 둔 첨부 주소만 받는다(아무 주소나 내려받지 않게) */
    static boolean allowed(String url) {
        return url != null && (url.startsWith("https://cdn.discordapp.com/attachments/") || url.startsWith("https://media.discordapp.net/attachments/"));
    }

    static String fileName(long issueId, int n, String url) {
        String path = URI.create(url).getPath();
        String base = path.substring(path.lastIndexOf('/') + 1);
        String ext = base.contains(".") ? base.substring(base.lastIndexOf('.')).toLowerCase() : ".png";
        if (!ext.matches("\\.(png|jpe?g|gif|webp)")) ext = ".png";
        return "issue-" + issueId + "-" + n + ext;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void tick() {
        try {
            var rows = jdbc.queryForList("""
                    SELECT ref_id, channel, ts FROM slack_message
                    WHERE kind = 'ISSUE' AND updated_at > now() - interval '2 days'
                    ORDER BY updated_at
                    """);
            Set<Long> seen = new HashSet<>();
            for (var r : rows) {
                long issueId = ((Number) r.get("ref_id")).longValue();
                if (!seen.add(issueId)) continue; // 카드가 여러 장이면 처음 카드에만
                postFor(issueId, (String) r.get("channel"), (String) r.get("ts"));
            }
        } catch (RuntimeException e) {
            log.warn("제보 그림 올리기 순회 실패: {}", e.getMessage());
        }
    }

    /** 한 이슈의 아직 안 올린 그림을 올린다. 올린 장수를 돌려준다 */
    int postFor(long issueId, String channel, String ts) {
        List<String> shots = cards.repro(issueId).screenshots().stream().filter(SlackShotPoster::allowed).distinct().toList();
        if (shots.isEmpty()) return 0;
        Set<String> done = new HashSet<>(jdbc.queryForList("SELECT url FROM slack_shot WHERE issue_id = ?", String.class, issueId));
        int already = done.size();
        int posted = 0;
        for (String url : shots) {
            if (done.contains(url)) continue;
            if (already + posted >= MAX_PER_ISSUE) break;
            byte[] data;
            try {
                data = fetcher.get(url);
            } catch (Exception e) {
                // 주소가 닫혔거나 그림이 아님 — 다시 시도해도 안 되니 기억해 둔다
                log.warn("제보 그림 받기 실패 issue={}: {}", issueId, e.getMessage());
                jdbc.update("INSERT INTO slack_shot (issue_id, url, ok) VALUES (?, ?, false) ON CONFLICT DO NOTHING", issueId, url);
                continue;
            }
            // 슬랙 올리기 실패(권한 없음 등)는 기억하지 않고 다음 순회에 다시 한다
            if (!web.postShot(channel, ts, fileName(issueId, already + posted + 1, url), data)) break;
            jdbc.update("INSERT INTO slack_shot (issue_id, url, ok) VALUES (?, ?, true) ON CONFLICT DO NOTHING", issueId, url);
            posted++;
        }
        return posted;
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    static byte[] download(String url) throws Exception {
        var res = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() != 200) throw new IllegalStateException("응답 " + res.statusCode() + "(주소가 닫혔을 수 있음)");
        String type = res.headers().firstValue("content-type").orElse("");
        if (!type.startsWith("image/")) throw new IllegalStateException("그림이 아님: " + type);
        if (res.body().length > MAX_BYTES) throw new IllegalStateException("10MB 넘음");
        return res.body();
    }
}
