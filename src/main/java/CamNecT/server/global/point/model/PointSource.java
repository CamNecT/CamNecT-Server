package CamNecT.server.global.point.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum PointSource {
    // 적립(EARN) 관련
    COMMENT_SELECTION("질문 답변 채택 적립"),
    COFFEECHAT_ACCEPTANCE("요청 수락 적립"),
    SIGNUP("가입 서류 승인 적립"),
    THREELIKES_REWARD("정보글 좋아요 보상"),

    // 사용(SPEND) 관련
    POST_ACCESS_PURCHASE("질문글 열람권 구매"),
    GIFTICON_PURCHASE("기프티콘 구매"),

    // 기타
    ADMIN_ADJUSTMENT("관리자 수동 조정");

    private final String description;

    public String describeTransaction(String eventKey) {
        // 과거 수락 원장에는 요청 종류를 구분할 수 없는 키도 있다.
        if (this == COFFEECHAT_ACCEPTANCE && eventKey != null) {
            if (eventKey.startsWith(PointEvent.TEAM_RECRUIT_PAIR_PREFIX)) return "팀원 모집 지원 수락 적립";
            if (eventKey.startsWith(PointEvent.COFFEECHAT_PAIR_PREFIX)) return "커피챗 수락 적립";
        }
        return description;
    }
}
