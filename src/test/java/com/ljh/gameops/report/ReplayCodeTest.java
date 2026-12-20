// 재현 코드 찾기·조각 맞추기·검사값·카드 한 줄 — 게임 저장소 view/kit/replay-codec.ts 와 같은 모양을 읽는지(외부 호출 없음)
package com.ljh.gameops.report;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayCodeTest {
    // 게임의 crc32 로 잰 값(node: replay-codec.ts crc32 / splitCode)
    static final String BODY = "AAAAAAAAAAbbbbbbbbbb", CRC = "188184f2";
    static final String WHOLE = "SZ1:" + CRC + ":" + BODY;
    static final String P1 = "SZ1:" + CRC + ":1/2:AAAAAAAAAA", P2 = "SZ1:" + CRC + ":2/2:bbbbbbbbbb";

    @Test
    void 검사값은_게임과_같다() {
        assertThat(ReplayCode.crc32("hello-World_123")).isEqualTo("01682747");
        assertThat(ReplayCode.crc32(BODY)).isEqualTo(CRC);
    }

    @Test
    void 코드_펜스_줄바꿈_앞뒤_말이_섞여도_뽑는다() {
        var parts = ReplayCode.find("보스에서 멈춰요\n```\n" + WHOLE + "\n```\n아이폰이에요");
        assertThat(parts).extracting(ReplayCode.Part::text).containsExactly(WHOLE);
        assertThat(ReplayCode.find("2/2 입니다 `" + P2 + "`")).extracting(ReplayCode.Part::index).containsExactly(2);
        assertThat(ReplayCode.find("SZ1 코드가 뭐예요?")).isEmpty();
    }

    @Test
    void 코드를_뺀_글_코드가_없으면_한_글자도_안_바뀐다() {
        String plain = "보스 웨이브에서 튕겨요ㅠ\n\n\n  버전 1.2.3 ";
        assertThat(ReplayCode.strip(plain)).isSameAs(plain);
        assertThat(ReplayCode.strip("보스에서 멈춰요\n```\n" + WHOLE + "\n```\n아이폰이에요")).isEqualTo("보스에서 멈춰요\n\n아이폰이에요");
        assertThat(ReplayCode.strip(WHOLE)).isEmpty();
    }

    @Test
    void 한_글_코드는_다_모인_코드() {
        var s = ReplayCode.read(ReplayCode.store(ReplayCode.find("멈춤 " + WHOLE)));
        assertThat(s).isEqualTo(new ReplayCode.Complete(CRC, WHOLE + "\n"));
    }

    @Test
    void 둘로_나눈_코드는_순서가_바뀌어도_맞춘다() {
        String first = ReplayCode.store(ReplayCode.find("뒤 조각 먼저 " + P2));
        assertThat(ReplayCode.read(first)).isEqualTo(new ReplayCode.Partial(CRC, 1, 2));
        String joined = ReplayCode.join(first, ReplayCode.find(P1));
        // 파일은 1/2, 2/2 순서로 한 줄씩
        assertThat(ReplayCode.read(joined)).isEqualTo(new ReplayCode.Complete(CRC, P1 + "\n" + P2 + "\n"));
        // 한 글에 둘 다 있어도
        assertThat(ReplayCode.read(ReplayCode.store(ReplayCode.find(P2 + "\n" + P1)))).isInstanceOf(ReplayCode.Complete.class);
    }

    @Test
    void 한_글자_틀린_코드나_안_맞는_조각은_손상() {
        assertThat(ReplayCode.read("SZ1:" + CRC + ":AAAAAAAAAAbbbbbbbbbc")).isInstanceOf(ReplayCode.Damaged.class);
        assertThat(ReplayCode.read(P1 + "\nSZ1:" + CRC + ":2/2:bbbbbbbbbB")).isInstanceOf(ReplayCode.Damaged.class);
        assertThat(ReplayCode.read(P1 + "\nSZ1:00000000:2/2:bbbbbbbbbb")).isInstanceOf(ReplayCode.Damaged.class);
        assertThat(ReplayCode.read(P1 + "\nSZ1:" + CRC + ":2/3:bbbbbbbbbb")).isInstanceOf(ReplayCode.Damaged.class);
        assertThat(ReplayCode.read("SZ1:" + CRC + ":3/2:bbbbbbbbbb")).isInstanceOf(ReplayCode.Damaged.class);
        assertThat(ReplayCode.read("코드 없음")).isNull();
    }

    @Test
    void 뒤_조각은_같은_8자리_덜_모인_코드에만_더한다() {
        String partial = ReplayCode.store(ReplayCode.find(P1));
        assertThat(ReplayCode.join(partial, ReplayCode.find("SZ1:00000000:2/2:bbbbbbbbbb"))).isNull();
        assertThat(ReplayCode.join(partial, ReplayCode.find(WHOLE))).isNull();
        assertThat(ReplayCode.join(ReplayCode.store(ReplayCode.find(WHOLE)), ReplayCode.find(P2))).isNull();
        // 같은 조각을 또 받아도 하나로
        assertThat(ReplayCode.read(ReplayCode.join(partial, ReplayCode.find(P1)))).isEqualTo(new ReplayCode.Partial(CRC, 1, 2));
    }

    @Test
    void 카드_한_줄_다섯_가지() {
        var complete = ReplayCode.read(WHOLE);
        var partial = ReplayCode.read(P1);
        var damaged = ReplayCode.read("SZ1:" + CRC + ":AAAAAAAAAAbbbbbbbbbc");
        assertThat(ReplayCode.cardLine(7, complete, false)).isEqualTo("🎬 `node tools/replay-report.ts reports/7.txt` · 파일은 댓글");
        assertThat(ReplayCode.cardLine(7, partial, true)).isEqualTo("🎬 조각 1/2 받음");
        assertThat(ReplayCode.cardLine(7, partial, false)).isEqualTo("🎬 코드 확인 필요");
        assertThat(ReplayCode.cardLine(7, damaged, true)).isEqualTo("🎬 코드 확인 필요");
        assertThat(ReplayCode.read("보스에서 튕겨요")).isNull(); // 코드 없는 글은 줄 없음(카드 그대로)
    }

    @Test
    void 조각을_기다리는_건_처음_조각부터_10분() {
        OffsetDateTime first = OffsetDateTime.parse("2026-12-21T10:00:00+09:00");
        assertThat(ReplayCode.waiting(first, first.plusMinutes(9).plusSeconds(59))).isTrue();
        assertThat(ReplayCode.waiting(first, first.plusMinutes(10))).isFalse();
    }
}
