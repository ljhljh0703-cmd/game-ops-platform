// 제보 그림 주소 거르기와 슬랙에 올릴 파일 이름 — 디스코드 첨부만, 확장자는 그림 것만
package com.ljh.gameops.channel.slack;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlackShotNameTest {
    @Test
    void 주소_거르기와_파일_이름() {
        assertThat(SlackShotPoster.allowed("https://media.discordapp.net/attachments/1/2/a.webp")).isTrue();
        assertThat(SlackShotPoster.allowed("https://cdn.discordapp.com/avatars/1/2.png")).isFalse();
        assertThat(SlackShotPoster.fileName(7, 2, "https://cdn.discordapp.com/attachments/1/2/Shot.JPEG?ex=1&is=2")).isEqualTo("issue-7-2.jpeg");
        assertThat(SlackShotPoster.fileName(7, 1, "https://cdn.discordapp.com/attachments/1/2/file")).isEqualTo("issue-7-1.png");
    }
}
