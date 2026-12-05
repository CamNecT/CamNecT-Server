package CamNecT.server;

import CamNecT.server.domain.chat.dto.message.ChatReadRange;
import CamNecT.server.domain.chat.service.ChatService;
import CamNecT.server.domain.activity.model.enums.ActivityCategory;
import CamNecT.server.domain.activity.model.external_activity.ExternalActivity;
import CamNecT.server.domain.activity.model.recruitment.TeamRecruitment;
import CamNecT.server.domain.activity.repository.recruitment.TeamRecruitmentRepository;
import CamNecT.server.domain.alumni.service.AlumniService;
import CamNecT.server.domain.chat.model.ChatRequest;
import CamNecT.server.domain.chat.model.ChatRoom;
import CamNecT.server.domain.chat.repository.ChatRepository;
import CamNecT.server.domain.community.model.Boards;
import CamNecT.server.domain.community.model.Comments.CommentLikes;
import CamNecT.server.domain.community.model.Comments.Comments;
import CamNecT.server.domain.community.model.Posts.Posts;
import CamNecT.server.domain.community.model.Posts.PostStats;
import CamNecT.server.domain.community.service.PostService;
import CamNecT.server.domain.activity.service.ActivityService;
import CamNecT.server.domain.activity.service.RecruitmentService;
import CamNecT.server.domain.community.model.enums.BoardCode;
import CamNecT.server.domain.community.model.enums.CommentStatus;
import CamNecT.server.domain.community.repository.Comments.CommentLikesRepository;
import CamNecT.server.domain.community.repository.Comments.CommentsRepository;
import CamNecT.server.domain.community.repository.BoardsRepository;
import CamNecT.server.domain.report.model.ReportCase;
import CamNecT.server.domain.report.model.TargetType;
import CamNecT.server.domain.report.repository.ReportCaseRepository;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.model.UserProfile;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.UserTagMap;
import CamNecT.server.global.common.response.ApiResponse;
import CamNecT.server.global.tag.model.Tag;
import CamNecT.server.global.tag.model.TagCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.hibernate.BaseSessionEventListener;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ServerQueryIntegrationTest {
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ChatRepository chats;
    @Autowired TeamRecruitmentRepository recruitments;
    @Autowired CommentsRepository comments;
    @Autowired CommentLikesRepository likes;
    @Autowired BoardsRepository boards;
    @Autowired ReportCaseRepository reports;
    @Autowired AlumniService alumni;
    @Autowired ObjectMapper json;
    @Autowired ActivityService activities;
    @Autowired RecruitmentService recruitmentDetails;
    @Autowired PostService posts;
    @Autowired TransactionTemplate transactions;

    @DynamicPropertySource
    static void useDisposableMysqlInCi(DynamicPropertyRegistry properties) {
        String url = System.getenv("QUERY_TEST_MYSQL_URL");
        if (url == null) return;
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        properties.add("spring.datasource.username", () -> System.getenv("PHONE_MYSQL_USERNAME"));
        properties.add("spring.datasource.password", () -> System.getenv("PHONE_MYSQL_PASSWORD"));
    }

    private Users user(String name) {
        var user = Users.builder().username(UUID.randomUUID().toString()).name(name).passwordHash("fixture").build();
        em.persist(user);
        return user;
    }

    private record ViewTargets(long owner, long reader, long post, long activity, long recruitment) {}

    private ViewTargets createViewTargets() {
        var owner = user("작성자");
        var reader = user("조회자");
        owner.changeStatus(UserStatus.ACTIVE);
        reader.changeStatus(UserStatus.ACTIVE);
        var board = boards.findByCode(BoardCode.INFO).orElseGet(() -> boards.save(Boards.of(BoardCode.INFO, "정보")));
        var post = Posts.create(board, owner, "중복 조회", "본문", true);
        em.persist(post);
        em.persist(PostStats.init(post));
        var activity = ExternalActivity.builder().user(owner).category(ActivityCategory.EXTERNAL).title("공고").build();
        em.persist(activity);
        var recruitment = TeamRecruitment.builder().userId(owner.getUserId()).activityId(activity.getActivityId())
                .title("모집").content("내용").recruitDeadline(LocalDate.now().plusDays(1)).build();
        em.persist(recruitment);
        em.flush();
        return new ViewTargets(owner.getUserId(), reader.getUserId(), post.getId(), activity.getActivityId(),
                recruitment.getRecruitId());
    }

    private void readAll(ViewTargets targets) {
        posts.getDetail(targets.reader(), targets.post());
        activities.recordView(targets.reader(), targets.activity());
        recruitmentDetails.getRecruitmentDetail(targets.reader(), targets.recruitment(), true);
    }

    private void assertViewTotals(ViewTargets targets, long expected) {
        assertThat(jdbc.queryForObject("SELECT view_count FROM post_stats WHERE post_id=?", Long.class,
                targets.post())).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT hot_score FROM post_stats WHERE post_id=?", Long.class,
                targets.post())).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT view_count FROM external_activities WHERE activity_id=?", Long.class,
                targets.activity())).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT view_count FROM team_recruitments WHERE recruit_id=?", Long.class,
                targets.recruitment())).isEqualTo(expected);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rolledBackViewsCanBeRetriedAndConcurrentFirstReadsCountOnceForEachTarget() throws Exception {
        ViewTargets targets = transactions.execute(status -> createViewTargets());
        try {
            transactions.executeWithoutResult(status -> {
                readAll(targets);
                em.flush();
                assertViewTotals(targets, 1);
                status.setRollbackOnly();
            });
            assertViewTotals(targets, 0);
            int readers = 4;
            var start = new CyclicBarrier(readers);
            try (var pool = Executors.newFixedThreadPool(readers)) {
                List<Future<Void>> reads = new ArrayList<>();
                for (int i = 0; i < readers; i++) {
                    reads.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        posts.getDetail(targets.reader(), targets.post());
                        start.await(10, TimeUnit.SECONDS);
                        activities.recordView(targets.reader(), targets.activity());
                        start.await(10, TimeUnit.SECONDS);
                        recruitmentDetails.getRecruitmentDetail(targets.reader(), targets.recruitment(), true);
                        return null;
                    }));
                }
                for (var read : reads) read.get(30, TimeUnit.SECONDS);
            }
            assertViewTotals(targets, 1);
        } finally {
            transactions.executeWithoutResult(status -> {
                jdbc.update("DELETE FROM post_viewers WHERE post_id=?", targets.post());
                jdbc.update("DELETE FROM activity_viewers WHERE activity_id=?", targets.activity());
                jdbc.update("DELETE FROM recruitment_viewers WHERE recruit_id=?", targets.recruitment());
                jdbc.update("DELETE FROM post_stats WHERE post_id=?", targets.post());
                jdbc.update("DELETE FROM posts WHERE post_id=?", targets.post());
                jdbc.update("DELETE FROM team_recruitments WHERE recruit_id=?", targets.recruitment());
                jdbc.update("DELETE FROM external_activities WHERE activity_id=?", targets.activity());
                jdbc.update("DELETE FROM users WHERE user_id IN (?,?)", targets.owner(), targets.reader());
            });
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "QUERY_TEST_MYSQL_URL", matches = ".+")
    void seoulMidnightDoesNotReopenTheWindowAndRepeatsDoNotExtendIt() {
        ViewTargets targets = createViewTargets();
        long start = Instant.parse("2026-12-02T14:59:59Z").getEpochSecond();
        String originalZone = jdbc.queryForObject("SELECT @@session.time_zone", String.class);
        try {
            jdbc.execute("SET SESSION time_zone = '+09:00'");
            jdbc.execute("SET SESSION timestamp = " + start + ".125001");
            readAll(targets);
            em.flush();
            assertViewTotals(targets, 1);
            assertThat(jdbc.queryForObject("SELECT last_counted_at FROM post_viewers WHERE post_id=? AND user_id=?",
                    LocalDateTime.class, targets.post(), targets.reader()))
                    .isEqualTo(LocalDateTime.parse("2026-12-02T14:59:59.125001"));
            jdbc.execute("SET SESSION time_zone = '-04:00'");
            long nextWindow = start + 86_400;
            for (String instant : List.of(Long.toString(start + 1), nextWindow + ".125000")) {
                jdbc.execute("SET SESSION timestamp = " + instant);
                readAll(targets);
                em.flush();
                assertViewTotals(targets, 1);
            }
            jdbc.execute("SET SESSION timestamp = " + nextWindow + ".125001");
            readAll(targets);
            em.flush();
            assertViewTotals(targets, 2);
        } finally {
            jdbc.execute("SET SESSION timestamp = 0");
            jdbc.update("SET SESSION time_zone = ?", originalZone);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "QUERY_TEST_MYSQL_URL", matches = ".+")
    void dateOnlyReceiptsWrittenByAnOlderServerKeepProtectingTheCounter() {
        ViewTargets targets = createViewTargets();
        jdbc.update("UPDATE post_stats SET view_count=18, hot_score=18 WHERE post_id=?", targets.post());
        em.clear();
        jdbc.update("INSERT INTO post_viewers (post_id,user_id,last_viewed_on) VALUES (?,?,'2026-12-02')",
                targets.post(), targets.reader());
        try {
            long endOfNextDay = Instant.parse("2026-12-03T14:59:59Z").getEpochSecond();
            jdbc.execute("SET SESSION timestamp = " + endOfNextDay);
            assertThat(posts.getDetail(targets.reader(), targets.post()).viewCount()).isEqualTo(18);
            jdbc.execute("SET SESSION timestamp = " + (endOfNextDay + 1));
            assertThat(posts.getDetail(targets.reader(), targets.post()).viewCount()).isEqualTo(19);

            // An older release can also advance the legacy date while retaining our previous precise timestamp.
            jdbc.update("UPDATE post_viewers SET last_viewed_on='2026-12-05' WHERE post_id=? AND user_id=?",
                    targets.post(), targets.reader());
            long endOfFollowingDay = Instant.parse("2026-12-06T14:59:59Z").getEpochSecond();
            jdbc.execute("SET SESSION timestamp = " + endOfFollowingDay);
            assertThat(posts.getDetail(targets.reader(), targets.post()).viewCount()).isEqualTo(19);
            jdbc.execute("SET SESSION timestamp = " + (endOfFollowingDay + 1));
            assertThat(posts.getDetail(targets.reader(), targets.post()).viewCount()).isEqualTo(20);
        } finally {
            jdbc.execute("SET SESSION timestamp = 0");
        }
    }

    private ChatRoom room(Users sender, Users receiver) {
        var request = ChatRequest.builder().requester(sender).receiver(receiver).requestInterest(List.of())
                .type(ChatRequest.RequestType.COFFEE_CHAT).content("테스트").build();
        em.persist(request);
        var room = ChatRoom.createRoom(request, sender, receiver);
        em.persist(room);
        em.flush();
        return room;
    }

    private void insertMessages(ChatRoom room, Users from, Users to, int count) {
        jdbc.batchUpdate("""
                insert into coffee_chat_message (cc_thread_id, sender_id, receiver_id, content, is_read, created_at, updated_at)
                values (?, ?, ?, ?, false, current_timestamp, current_timestamp)
                """, IntStream.range(0, count).mapToObj(i -> new Object[]{
                        room.getId(), from.getUserId(), to.getUserId(), "message-" + i}).toList());
    }

    @Autowired ChatService chatService;

    @Test
    void roomEntryKeepsOlderUnreadUntilDisplayedAndAcknowledged() {
        var sender = user("보낸이");
        var reader = user("읽는이");
        var room = room(sender, reader);
        Long roomId = room.getId();
        Long userId = reader.getUserId();
        insertMessages(room, sender, reader, 1);
        insertMessages(room, reader, sender, 1);
        insertMessages(room, sender, reader, 1000);
        long first = chats.findUnreadBoundary(roomId, userId).orElseThrow().getFirstId();

        assertThat(chatService.getRoomWithDetails(roomId, userId, false).getFirstUnreadMessageId()).isEqualTo(first);
        var recent = chatService.getRoomWithDetails(roomId, userId);
        assertThat(recent.getFirstUnreadMessageId()).isEqualTo(first);
        assertThat(recent.getChatList()).hasSize(1000);
        assertThat(chats.countByRoom_IdAndReceiver_UserIdAndIsReadFalse(roomId, userId)).isEqualTo(1001);
        assertThat(chatService.firstUnreadForSubscription(roomId, reader)).isEqualTo(first);
        var before = chatService.getMessagePage(roomId, userId, recent.getChatList().getFirst().getMessageId(), null, 2);
        assertThat(before.messages()).hasSize(2);
        assertThat(before.hasMore()).isFalse();
        assertThat(before.messages().getFirst().getMessageId()).isEqualTo(first);

        var page = chatService.getMessagePage(roomId, userId, null, first, 3);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextBeforeId()).isNull();
        assertThat(page.nextFromId()).isGreaterThan(page.messages().getLast().getMessageId());
        assertThat(chatService.getMessagePage(roomId, userId, null, page.nextFromId(), 1).messages().getFirst().getMessageId()).isEqualTo(page.nextFromId());
        long through = page.messages().getLast().getMessageId();
        var skipped = new ChatReadRange(through, through);
        assertThat(chatService.acknowledgeMessages(roomId, userId, skipped).firstUnreadMessageId()).isEqualTo(first);
        var range = new ChatReadRange(first, through);
        var acknowledged = chatService.acknowledgeMessages(roomId, userId, range);
        assertThat(acknowledged.updatedCount()).isEqualTo(2);
        assertThat(acknowledged.firstUnreadMessageId()).isGreaterThan(through);
        assertThat(chatService.acknowledgeMessages(roomId, userId, range).updatedCount()).isZero();
        assertThat(chats.countByRoom_IdAndReceiver_UserIdAndIsReadFalse(roomId, sender.getUserId())).isEqualTo(1);
        assertThat(chats.countByRoom_IdAndReceiver_UserIdAndIsReadFalse(roomId, userId)).isEqualTo(999);
    }

    @Test
    void roomCursorBreaksTimestampTiesAndKeepsUnreadCountAcrossPages() {
        var reader = user("읽는이");
        Long id = reader.getUserId();
        assertThat(chatService.getRoomPage(id, null, null, null, 1).chatRoomList()).isEmpty();
        var first = room(user("하나"), reader);
        var second = room(user("둘"), reader);
        var third = room(user("셋"), reader);
        for (var room : List.of(first, second, third)) {
            insertMessages(room, room.getRequester(), reader, 1);
        }
        var tied = LocalDateTime.of(2026, 1, 1, 12, 0);
        jdbc.update("update coffee_chat_thread set last_message_at = ? where receiver_id = ?", tied, id);
        em.clear();

        var page = chatService.getRoomPage(id, ChatRequest.RequestType.COFFEE_CHAT, null, null, 1);
        assertThat(page.chatRoomList()).hasSize(1);
        assertThat(page.nextCursorRoomId()).isEqualTo(third.getId());
        assertThat(page.totalUnreadCount()).isEqualTo(3L);
        jdbc.update("update coffee_chat_thread set last_message_at = ? where cc_thread_id = ?", tied.plusHours(1), third.getId());
        em.clear();
        var rest = chatService.getRoomPage(id, ChatRequest.RequestType.COFFEE_CHAT, page.nextCursorTime(), page.nextCursorRoomId(), 2);
        assertThat(rest.chatRoomList()).extracting(r -> r.getRoomId()).containsExactly(second.getId(), first.getId());
        assertThat(rest.nextCursorRoomId()).isNull();
        assertThat(rest.totalUnreadCount()).isEqualTo(3L);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 20})
    void firstRoomPageLimitsProfileAndMessageEnrichmentAsHistoryGrows(int roomCount) {
        var reader = user("읽는이");
        Long id = reader.getUserId();
        for (int i = 0; i < roomCount; i++) {
            var sender = user("송신 " + i);
            var room = room(sender, reader);
            insertMessages(room, sender, reader, 1);
        }
        em.clear();
        var statements = new Statements();
        em.unwrap(Session.class).addEventListeners(statements);
        var page = chatService.getRoomPage(id, null, null, null, 1);
        assertThat(page.chatRoomList()).hasSize(1);
        assertThat(page.chatRoomList().getFirst().getLastMessage()).isEqualTo("message-0");
        assertThat(page.totalUnreadCount()).isEqualTo(roomCount);
        assertThat(statements.prepared).isLessThanOrEqualTo(10);
    }

    private static class Statements extends BaseSessionEventListener {
        int prepared;
        @Override public void jdbcPrepareStatementStart() { prepared++; }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 20})
    void alumniSearchFetchesProfilesAndUsersTogether(int size) {
        var viewer = user("조회자");
        viewer.changeStatus(UserStatus.ACTIVE);
        String searchName = "동문-" + UUID.randomUUID();
        for (int i = 0; i <= size; i++) {
            var alumnus = user(searchName + "-" + i);
            alumnus.changeStatus(UserStatus.ACTIVE);
            em.persist(UserProfile.builder().user(alumnus).build());
        }
        Long viewerId = viewer.getUserId();
        em.flush();
        em.clear();

        Statements statements = new Statements();
        em.unwrap(Session.class).addEventListeners(statements);
        var results = alumni.searchAlumni(viewerId, searchName, List.of(), PageRequest.of(0, size));
        assertThat(results.getContent()).hasSize(size);
        assertThat(results.getTotalElements()).isEqualTo(size + 1);
        assertThat(results.hasNext()).isTrue();
        assertThat(statements.prepared).isLessThanOrEqualTo(8);

        var last = alumni.searchAlumni(viewerId, searchName, List.of(), PageRequest.of(1, size));
        assertThat(last.getContent()).hasSize(1);
        assertThat(last.getTotalElements()).isEqualTo(size + 1);
        assertThat(last.hasNext()).isFalse();

        var beyond = alumni.searchAlumni(viewerId, searchName, List.of(), PageRequest.of(Integer.MAX_VALUE, 1));
        assertThat(beyond.getContent()).isEmpty();
        assertThat(beyond.isLast()).isTrue();
        assertThat(beyond.getTotalElements()).isEqualTo(size + 1);
    }

    @Test
    void alumniCountStaysConstantWhenTagsNarrowTheSearch() {
        var viewer = user("조회자");
        viewer.changeStatus(UserStatus.ACTIVE);
        var page = PageRequest.of(0, 1);
        long baseline = alumni.searchAlumni(viewer.getUserId(), null, List.of(), page).getTotalAlumniCount();
        var category = TagCategory.builder().code("alumni-test").name("동문 검색").build();
        em.persist(category);
        var first = Tag.builder().category(category).name("첫째").build();
        var second = Tag.builder().category(category).name("둘째").build();
        em.persist(first);
        em.persist(second);
        createAlumnus("첫째만", first);
        createAlumnus("둘 다", first, second);
        createAlumnus("태그 없음");
        var all = alumni.searchAlumni(viewer.getUserId(), null, List.of(), page);
        assertThat(all.getTotalElements()).isEqualTo(baseline + 3);
        assertThat(all.getTotalAlumniCount()).isEqualTo(all.getTotalElements());

        var single = alumni.searchAlumni(viewer.getUserId(), null, List.of(first.getId()), page);
        assertThat(single.getTotalElements()).isEqualTo(2);
        assertThat(single.getTotalAlumniCount()).isEqualTo(all.getTotalElements());

        var both = List.of(first.getId(), second.getId());
        var intersection = alumni.searchAlumni(viewer.getUserId(), null, both, page);
        JsonNode response = json.valueToTree(ApiResponse.success(intersection));
        assertThat(response.at("/data/content").size()).isOne();
        assertThat(response.at("/data/totalElements").longValue()).isOne();
        assertThat(response.at("/data/totalAlumniCount").longValue()).isEqualTo(baseline + 3);

        var empty = alumni.searchAlumni(viewer.getUserId(), "첫째만", both, page);
        assertThat(empty.getTotalElements()).isZero();
        assertThat(empty.getTotalAlumniCount()).isEqualTo(all.getTotalElements());
    }

    private void createAlumnus(String name, Tag... tags) {
        var member = user(name);
        member.changeStatus(UserStatus.ACTIVE);
        em.persist(UserProfile.builder().user(member).build());
        for (Tag tag : tags) {
            em.persist(UserTagMap.builder().userId(member.getUserId()).tagId(tag.getId()).build());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 1000})
    void readRangeIsConstantCostInStatementsAndExcludesLaterOrOppositeMessages(int size) {
        var sender = user("보낸이");
        var reader = user("읽는이");
        var room = room(sender, reader);
        insertMessages(room, reader, sender, 1);
        insertMessages(room, sender, reader, size);
        Statements statements = new Statements();
        em.unwrap(Session.class).addEventListeners(statements);
        var boundary = chats.findUnreadBoundary(room.getId(), reader.getUserId());
        assertThat(statements.prepared).isEqualTo(1);
        if (size == 0) {
            assertThat(boundary).isEmpty();
            return;
        }
        var edge = boundary.orElseThrow();
        assertThat(edge.getContent()).isEqualTo("message-" + (size - 1));
        insertMessages(room, sender, reader, 1);
        var time = LocalDateTime.of(2026, 1, 1, 8, 0);
        assertThat(chats.markUnreadRange(room.getId(), reader.getUserId(), edge.getFirstId(), edge.getLastId(), time))
                .isEqualTo(size);
        assertThat(statements.prepared).isEqualTo(2);
        assertThat(chats.getReferenceById(edge.getFirstId()).getReadAt()).isEqualTo(time);
        assertThat(chats.getReferenceById(edge.getLastId()).getUpdatedAt()).isEqualTo(time);
        assertThat(chats.markUnreadRange(room.getId(), reader.getUserId(), edge.getFirstId(), edge.getLastId(), time)).isZero();

        // The old room count includes an exited room, while the badge total excludes it.
        room.leave(reader.getUserId());
        em.flush();
        var participants = List.of(sender.getUserId(), reader.getUserId());
        int before = statements.prepared;
        var counts = chats.countForDelivery(room.getId(), participants);
        assertThat(statements.prepared - before).isOne();
        assertThat(counts).hasSize(2);
        for (var row : counts) {
            assertThat(row.getRoomUnread()).isEqualTo(1);
            assertThat(row.getTotalUnread()).isEqualTo(chats.countVisibleUnreadByUserId(row.getUserId()));
        }
    }

    @Test
    void recruitmentAuthorNamesAreLoadedInOneStatement() {
        var author = user("모집 작성자");
        var activity = ExternalActivity.builder().user(author).category(ActivityCategory.EXTERNAL)
                .title("공고").context("내용").build();
        em.persist(activity);
        for (int i = 0; i < 50; i++) {
            em.persist(TeamRecruitment.builder().userId(author.getUserId()).activityId(activity.getActivityId())
                    .title("모집 " + i).content("내용").recruitDeadline(LocalDate.now().plusDays(1)).build());
        }
        em.flush();
        em.clear();
        Statements statements = new Statements();
        em.unwrap(Session.class).addEventListeners(statements);
        var rows = recruitments.findWithAuthorsByActivityId(activity.getActivityId());
        assertThat(rows).hasSize(50).allSatisfy(row ->
                assertThat(row.getRecruitment().toDto(activity.getTitle(), row.getAuthorName()).userName()).isEqualTo("모집 작성자"));
        assertThat(statements.prepared).isOne();
    }

    @Test
    void replyLikesStayWithinVisibleRootsAndCountSoftDeletedReplies() {
        var owner = user("작성자");
        var board = boards.findByCode(BoardCode.INFO).orElseGet(() -> boards.save(Boards.of(BoardCode.INFO, "정보")));
        var post = Posts.create(board, owner, "제목", "내용", false);
        em.persist(post);
        var root = Comments.create(post, owner.getUserId(), null, "루트");
        var otherRoot = Comments.create(post, owner.getUserId(), null, "다른 루트");
        em.persist(root);
        em.persist(otherRoot);
        var reply = Comments.create(post, owner.getUserId(), root, "삭제");
        var hidden = Comments.create(post, owner.getUserId(), root, "숨김");
        reply.deleteSoft();
        hidden.hide();
        em.persist(reply);
        em.persist(hidden);
        for (Comments item : List.of(root, otherRoot, reply, hidden)) em.persist(CommentLikes.of(item, owner.getUserId()));
        em.flush();
        var roots = List.of(root.getId());
        var visible = List.of(CommentStatus.PUBLISHED, CommentStatus.DELETED);
        assertThat(comments.findRepliesInDisplayOrder(post.getId(), roots, visible)).containsExactly(reply);
        assertThat(likes.countForRootPage(post.getId(), roots, visible)).extracting(CommentLikesRepository.LikeCountRow::getCommentId)
                .containsExactlyInAnyOrder(root.getId(), reply.getId());
    }

    @Test
    void reportPageFetchesNamesAndKeepsItsFullCount() {
        for (int i = 0; i < 3; i++) {
            var reported = user("신고 대상 " + i);
            em.persist(ReportCase.open("USER:" + reported.getUserId(), reported, reported.getUserId(), TargetType.USER));
        }
        em.flush();
        em.clear();
        Statements statements = new Statements();
        em.unwrap(Session.class).addEventListeners(statements);
        var page = reports.findAllByFilters(TargetType.USER, null, PageRequest.of(0, 2));
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).hasSize(2).allSatisfy(row ->
                assertThat(row.getReportedUser().getName()).startsWith("신고 대상"));
        assertThat(statements.prepared).isEqualTo(2);
    }
}
