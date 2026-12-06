package CamNecT.server.domain.alumni.repository;

import CamNecT.server.domain.chat.model.ChatRequest;
import CamNecT.server.domain.chat.model.QChatRequest;
import CamNecT.server.domain.users.model.QUserProfile;
import CamNecT.server.domain.users.model.QUsers;
import CamNecT.server.domain.users.model.QUserTagMap;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.core.types.dsl.NumberPath;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class AlumniRepositoryImpl implements AlumniRepositoryCustom {

    private static final int NEW_MEMBER_DAYS = 14;
    private final JPAQueryFactory queryFactory;

    @Override
    public List<Long> findAlumniIdsByConditions(Long myId, String name, List<Long> tagIdList, Pageable pageable) {

        QUsers user = QUsers.users;
        QUserTagMap commonTagMap = new QUserTagMap("commonTagMap");

        List<Long> myTagIds = (myId != null) ? queryFactory
                .select(QUserTagMap.userTagMap.tagId)
                .from(QUserTagMap.userTagMap)
                .where(QUserTagMap.userTagMap.userId.eq(myId))
                .fetch()
                : Collections.emptyList();

        // 항상 left join은 한다 (별칭이 SQL에 항상 등장)
        BooleanExpression joinCond = myTagIds.isEmpty()
                ? Expressions.FALSE
                : commonTagMap.tagId.in(myTagIds);

        NumberExpression<Long> commonTagCount = commonTagMap.tagId.count().coalesce(0L);

        return matchingAlumni(myId, name, tagIdList)
                .select(user.userId)
                .leftJoin(commonTagMap).on(
                        commonTagMap.userId.eq(user.userId).and(joinCond)
                )
                .groupBy(user.userId, user.createdAt)
                .orderBy(
                        commonTagCount.desc(),
                        user.createdAt.desc(),
                        user.userId.desc()
                )
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();
    }

    @Override
    public List<Long> findDiscoveryIds(Long myId, String name, List<Long> tagIdList, LocalDateTime started,
                                       Pageable pageable) {
        QUsers user = QUsers.users;
        String seed = myId + ":" + started + ":";
        StringExpression draw = Expressions.stringTemplate("md5(concat({0}, str({1})))", seed, user.userId);
        StringExpression extraDraw = Expressions.stringTemplate("md5(concat({0}, str({1})))", seed + "new:", user.userId);
        // Lower hashes appear first. New members get the better of two independent draws.
        StringExpression rank = new CaseBuilder().when(user.createdAt.goe(started.minusDays(NEW_MEMBER_DAYS)))
                .then(Expressions.stringTemplate("least({0}, {1})", draw, extraDraw)).otherwise(draw);
        return matchingAlumni(myId, name, tagIdList)
                .select(user.userId)
                .where(user.createdAt.loe(started))
                .orderBy(rank.asc(), user.userId.asc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();
    }

    @Override
    public long countAlumniByConditions(Long myId, String name, List<Long> tagIdList, LocalDateTime started) {
        QUsers user = QUsers.users;
        return matchingAlumni(myId, name, tagIdList).where(user.createdAt.loe(started))
                .select(user.userId.count()).fetchOne();
    }

    private JPAQuery<Users> matchingAlumni(Long myId, String name, List<Long> tagIdList) {
        QUsers user = QUsers.users;
        QUserProfile profile = QUserProfile.userProfile;
        return queryFactory.selectFrom(user)
                .join(profile).on(profile.userId.eq(user.userId))
                .where(
                        myId == null ? null : user.userId.ne(myId),
                        user.status.eq(UserStatus.ACTIVE),
                        user.username.notIn("admin", "camnect"),
                        nameContains(name),
                        hasAllTags(tagIdList, user.userId)
                );
    }

    /**
     * 이름 검색 조건
     */
    private BooleanExpression nameContains(String name) {
        if (!StringUtils.hasText(name)) {
            return null;
        }
        return QUsers.users.name.contains(name);
    }

    /**
     * 모든 태그를 가지고 있는지 확인하는 조건
     * tagIdList의 모든 태그를 가진 유저만 필터링
     */
    private BooleanExpression hasAllTags(List<Long> tagIdList, com.querydsl.core.types.dsl.NumberPath<Long> userId) {
        if (CollectionUtils.isEmpty(tagIdList)) {
            return null;
        }

        QUserTagMap subTagMap = new QUserTagMap("subTagMap");

        // 서브쿼리: 해당 유저가 tagIdList의 태그를 모두 가지고 있는지 확인
        return userId.in(
                JPAExpressions
                        .select(subTagMap.userId)
                        .from(subTagMap)
                        .where(subTagMap.tagId.in(tagIdList))
                        .groupBy(subTagMap.userId)
                        .having(subTagMap.tagId.countDistinct().eq((long) tagIdList.size()))
        );
    }

    private BooleanExpression excludeAlreadyCoffeeChatAccepted(Long myId, NumberPath<Long> targetUserId) {
        if (myId == null) return null;

        QChatRequest cr = new QChatRequest("cr");

        BooleanExpression meToYou = cr.requester.userId.eq(myId).and(cr.receiver.userId.eq(targetUserId));
        BooleanExpression youToMe = cr.requester.userId.eq(targetUserId).and(cr.receiver.userId.eq(myId));

        return JPAExpressions
                .selectOne().from(cr)
                .where(
                        cr.type.eq(ChatRequest.RequestType.COFFEE_CHAT),
                        cr.status.eq(ChatRequest.RequestStatus.ACCEPTED),
                        meToYou.or(youToMe)
                ).notExists();
    }
}
