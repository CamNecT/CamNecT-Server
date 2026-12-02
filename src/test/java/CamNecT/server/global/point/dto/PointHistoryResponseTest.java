package CamNecT.server.global.point.dto;

import CamNecT.server.global.point.model.PointEvent;
import CamNecT.server.global.point.model.PointSource;
import CamNecT.server.global.point.model.PointTransaction;
import CamNecT.server.global.point.model.TransactionType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PointHistoryResponseTest {
    @Test
    void questionAccessPurchaseShowsThePurchasedBoardAndOriginalDebit() {
        var event = PointEvent.postAccess(1L, 2L);
        var item = item(event, TransactionType.SPEND, -100);

        assertThat(item.description()).isEqualTo("질문글 열람권 구매");
        assertThat(item.source()).isEqualTo(PointSource.POST_ACCESS_PURCHASE);
        assertThat(item.pointChange()).isEqualTo(-100);
    }

    @Test
    void acceptanceRewardsSharingASourceDescribeTheirOwnRequestType() {
        assertThat(item(PointEvent.teamRecruitAccepted(1L, 2L, 3L), TransactionType.EARN, 500).description())
                .isEqualTo("팀원 모집 지원 수락 적립");
        assertThat(item(PointEvent.coffeeChatAccepted(1L, 2L, 3L), TransactionType.EARN, 500).description())
                .isEqualTo("커피챗 수락 적립");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "COFFEECHAT_ACCEPTANCE:1:3")
    void untypedHistoricalAcceptanceDoesNotClaimASpecificRequestType(String key) {
        var legacy = new PointEvent(PointSource.COFFEECHAT_ACCEPTANCE, null, 3L, key);
        assertThat(item(legacy, TransactionType.EARN, 500).description()).isEqualTo("요청 수락 적립");
    }

    private PointHistoryResponse.Item item(PointEvent event, TransactionType type, int amount) {
        return PointHistoryResponse.Item.from(PointTransaction.builder()
                .sourceType(event.source()).eventKey(event.eventKey())
                .transactionType(type).pointChange(amount).balanceAfter(1000).build());
    }
}
