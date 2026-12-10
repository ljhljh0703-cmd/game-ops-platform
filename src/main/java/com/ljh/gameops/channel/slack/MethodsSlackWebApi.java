// 실제 슬랙 Web API 로 거는 구현 — 봇 토큰 하나로 views.open · chat.update 를 부른다(추가 권한 불필요: chat:write 는 이미 있음)
package com.ljh.gameops.channel.slack;

import com.ljh.gameops.notify.IssueCard;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.request.chat.ChatUpdateRequest;
import com.slack.api.methods.request.views.ViewsOpenRequest;
import com.slack.api.model.view.View;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MethodsSlackWebApi implements SlackWebApi {
    private static final Logger log = LoggerFactory.getLogger(MethodsSlackWebApi.class);
    private final MethodsClient client;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    public MethodsSlackWebApi(MethodsClient client) { this.client = client; }

    @jakarta.annotation.PreDestroy
    void stop() { pool.shutdown(); }

    @Override
    public boolean openView(String triggerId, View view) {
        try {
            var r = client.viewsOpen(ViewsOpenRequest.builder().triggerId(triggerId).view(view).build());
            if (!r.isOk()) log.warn("슬랙 입력 창 열기 실패: {} {}", r.getError(), r.getResponseMetadata());
            return r.isOk();
        } catch (Exception e) {
            log.warn("슬랙 입력 창 열기 실패: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void updateCard(String channel, String ts, IssueCard card) {
        update(channel, ts, card.gameName() + " #" + card.issueId() + " · " + card.title(), SlackCards.card(card, null));
    }

    @Override
    public void updateRulesCard(String channel, String ts, com.ljh.gameops.notify.RuleChangeCard card) {
        update(channel, ts, "분류 규칙 #" + card.versionId(), SlackCards.rulesCard(card));
    }

    @Override
    public void updatePatchCard(String channel, String ts, com.ljh.gameops.notify.PatchCard card) {
        update(channel, ts, card.title(), SlackCards.patchCard(card));
    }

    @Override
    public void updateDigestCard(String channel, String ts, com.ljh.gameops.notify.DigestCard card) {
        update(channel, ts, "최근 피드백 정리 #" + card.digestId(), SlackCards.digestCard(card));
    }

    @Override
    public boolean publishHome(String userId, View view) {
        try {
            var r = client.viewsPublish(com.slack.api.methods.request.views.ViewsPublishRequest.builder().userId(userId).view(view).build());
            if (!r.isOk()) log.warn("슬랙 홈 올리기 실패: {} {}", r.getError(), r.getResponseMetadata());
            return r.isOk();
        } catch (Exception e) {
            log.warn("슬랙 홈 올리기 실패: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean postShot(String channel, String threadTs, String fileName, byte[] data) {
        // 라이브러리의 한 번에 올리기는 앞 단계가 실패하면 이유 없이 멈춰서(null), 세 단계를 직접 부른다
        try {
            var url = client.filesGetUploadURLExternal(com.slack.api.methods.request.files.FilesGetUploadURLExternalRequest.builder()
                    .filename(fileName).length(data.length).build());
            if (!url.isOk()) {
                log.warn("슬랙 그림 올리기 실패(주소 받기): {} {}", url.getError(), url.getNeeded());
                return false;
            }
            var put = java.net.http.HttpClient.newHttpClient().send(
                    java.net.http.HttpRequest.newBuilder(java.net.URI.create(url.getUploadUrl()))
                            .timeout(java.time.Duration.ofSeconds(30))
                            .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(data)).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding());
            if (put.statusCode() != 200) {
                log.warn("슬랙 그림 올리기 실패(파일 보내기): 응답 {}", put.statusCode());
                return false;
            }
            var done = client.filesCompleteUploadExternal(com.slack.api.methods.request.files.FilesCompleteUploadExternalRequest.builder()
                    .files(List.of(com.slack.api.methods.request.files.FilesCompleteUploadExternalRequest.FileDetails.builder()
                            .id(url.getFileId()).title(fileName).build()))
                    .channelId(channel).threadTs(threadTs).build());
            if (!done.isOk()) log.warn("슬랙 그림 올리기 실패(마무리): {} {}", done.getError(), done.getNeeded());
            return done.isOk();
        } catch (Exception e) {
            log.warn("슬랙 그림 올리기 실패: {}", e.toString(), e);
            return false;
        }
    }

    private void update(String channel, String ts, String text, com.slack.api.model.Attachment attachment) {
        if (channel == null || ts == null) return;
        pool.submit(() -> {
            try {
                var r = client.chatUpdate(ChatUpdateRequest.builder().channel(channel).ts(ts).text(text)
                        .attachments(List.of(attachment)).build());
                if (!r.isOk()) log.warn("슬랙 카드 바꾸기 실패: {}", r.getError());
            } catch (Exception e) {
                log.warn("슬랙 카드 바꾸기 실패: {}", e.getMessage());
            }
        });
    }
}
