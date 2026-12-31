package CamNecT.server.domain.activity.ingestion;

import CamNecT.server.domain.activity.dto.request.AdminActivityRequest;
import CamNecT.server.domain.activity.model.enums.ActivityCategory;
import CamNecT.server.domain.activity.repository.external_activity.ExternalActivityRepository;
import CamNecT.server.domain.activity.repository.external_activity.ExternalActivityTagRepository;
import CamNecT.server.global.tag.ReaderTagIds;
import CamNecT.server.global.tag.model.Tag;
import CamNecT.server.global.tag.model.TagCategory;
import CamNecT.server.global.tag.repository.TagCategoryRepository;
import CamNecT.server.global.tag.repository.TagRepository;
import CamNecT.server.domain.activity.service.ActivityService;
import CamNecT.server.domain.users.model.*;
import CamNecT.server.domain.users.repository.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.activity-import.expiry-enabled=false")
class ActivityImportIntegrationTest {
    private static final String SECRET = "integration-test-only-signing-key-123456789";
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper mapper;
    @Autowired ActivityImportRepository imports;
    @Autowired ExternalActivityRepository activities;
    @Autowired ExternalActivityTagRepository activityTags;
    @Autowired TagRepository tags;
    @Autowired TagCategoryRepository categories;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired ActivityService service;
    @Autowired ActivityImportService importService;
    @Autowired CamNecT.server.global.jwt.util.JwtUtil jwt;
    @Autowired CamNecT.server.global.jwt.service.TokenSessionService sessions;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean ActivityImportProperties properties;
    @LocalServerPort int port;
    long authorId;
    long tagId;

    @BeforeAll static void keepSyntheticTagIdsOutsideTheReaderCatalog(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("alter table tags alter column tag_id restart with 10000");
    }

    @BeforeEach void setup() {
        imports.deleteAll();
        activityTags.deleteAll();
        activities.deleteAll();
        var category = categories.save(TagCategory.builder().name("검색").code("test-" + UUID.randomUUID().toString().substring(0, 12)).build());
        tagId = tags.save(Tag.builder().name("취업").category(category).build()).getId();
        authorId = createUser(UserRole.ADMIN);
        when(properties.enabled()).thenReturn(true);
        when(properties.sharedSecret()).thenReturn(SECRET);
        when(properties.authorUserId()).thenReturn(authorId);
    }

    private long createUser(UserRole role) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            var user = users.save(Users.builder().username("crawler-" + UUID.randomUUID()).name("캠넥트 활동 안내")
                    .passwordHash("not-a-login-credential").role(role).status(UserStatus.ACTIVE).build());
            profiles.save(UserProfile.builder().user(user).build());
            return user.getUserId();
        });
    }

    private Map<String, Object> payload(long revision) {
        var value = new LinkedHashMap<String, Object>();
        value.put("articleId", "1210911");
        value.put("tagIds", List.of(tagId));
        value.put("revision", revision);
        value.put("contentHash", ActivityImportAuth.sha256(("revision" + revision).getBytes(StandardCharsets.UTF_8)));
        value.put("title", "[수영구청] 대학생 경진대회");
        value.put("content", "공모전 안내\n원문: https://job.konkuk.ac.kr/bbs/job/4084/1210911/artclView.do");
        value.put("applyEndDate", "2030-10-30");
        value.put("applyEndAt", "2030-10-30T18:00:00+09:00");
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aWQAAAABJRU5ErkJggg==");
        value.put("thumbnail", Map.of("contentType", "image/png", "sha256", ActivityImportAuth.sha256(png),
                "base64", Base64.getEncoder().encodeToString(png)));
        return value;
    }

    private ResponseEntity<JsonNode> post(Map<String, Object> payload) throws Exception {
        return post(payload, SECRET, Instant.now().getEpochSecond());
    }

    private ResponseEntity<JsonNode> readAsAuthor(String path) {
        return readAs(authorId, UserRole.ADMIN, path);
    }

    private ResponseEntity<JsonNode> readAs(long userId, UserRole role, String path) {
        return requestAs(userId, role, path, HttpMethod.GET);
    }

    private ResponseEntity<JsonNode> requestAs(long userId, UserRole role, String path, HttpMethod method) {
        String sessionId = UUID.randomUUID().toString();
        String access = jwt.generateAccessToken(userId, role, sessionId);
        sessions.create(userId, access, jwt.generateRefreshToken(userId, role, sessionId));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(access);
        return http.exchange(path, method, new HttpEntity<>(headers), JsonNode.class);
    }

    private void assertOnlyActivities(ResponseEntity<JsonNode> response, Long... expectedIds) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var data = response.getBody().path("data");
        assertThat(data.path("numberOfElements").asInt(-1)).isEqualTo(expectedIds.length);
        assertThat(data.path("last").asBoolean()).isTrue();
        assertThat(data.path("content").isArray()).isTrue();
        var ids = new ArrayList<Long>();
        data.path("content").forEach(item -> ids.add(item.path("activityId").asLong()));
        assertThat(ids).containsExactlyInAnyOrder(expectedIds);
    }

    private void assertActivityNotFound(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().path("code").asInt()).isEqualTo(46402);
    }

    private ResponseEntity<JsonNode> post(Map<String, Object> payload, String secret, long timestamp) throws Exception {
        return postTo(payload, secret, timestamp, ActivityImportAuth.PATH, ActivityImportAuth.PATH);
    }

    private ResponseEntity<JsonNode> postTo(Map<String, Object> payload, String secret, long timestamp,
                                            String path, String signedPath) throws Exception {
        byte[] body = mapper.writeValueAsBytes(payload);
        String message = timestamp + "\nPOST\n" + signedPath + "\n" + ActivityImportAuth.sha256(body);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Crawler-Timestamp", Long.toString(timestamp));
        headers.set("X-Crawler-Signature", HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8))));
        return http.postForEntity(path, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test void isolatesBoardsAndAppliesStudentDeadlineExtensionWithoutDuplication() throws Exception {
        assertThat(post(payload(1)).getStatusCode()).isEqualTo(HttpStatus.OK);
        String path = ActivityImportAuth.STUDENT_PATH;
        long now = Instant.now().getEpochSecond();
        var student = payload(1);
        student.remove("thumbnail");
        student.remove("tagIds");
        assertThat(postTo(student, SECRET, now, path, ActivityImportAuth.PATH).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        var created = postTo(student, SECRET, now, path, path);
        assertThat(created.getBody().at("/data/status").asText()).isEqualTo("CREATED");
        long id = created.getBody().at("/data/activityId").asLong();
        assertThat(activities.findById(id).orElseThrow().getOfficialUrl()).isEqualTo(
                "https://www.konkuk.ac.kr/bbs/konkuk/238/1210911/artclView.do");
        assertThat(postTo(student, SECRET, now, path, path).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
        var extended = payload(2);
        extended.remove("thumbnail");
        extended.remove("tagIds");
        extended.put("applyEndDate", "2030-11-02");
        extended.put("applyEndAt", "2030-11-02T09:00:00+09:00");
        assertThat(postTo(extended, SECRET, now, path, path).getBody().at("/data/status").asText()).isEqualTo("UPDATED");
        assertThat(activities.findById(id).orElseThrow().getApplyEndAt()).isEqualTo(Instant.parse("2030-11-02T00:00:00Z"));
        assertThat(activities.count()).isEqualTo(2);
    }

    @Test void publishesIntoRealActivityListAndDetailWithThumbnailAndExactDeadline() throws Exception {
        var result = post(payload(1));
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().at("/data/status").asText()).isEqualTo("CREATED");
        long id = result.getBody().at("/data/activityId").asLong();
        var listing = service.getActivities(authorId, ActivityCategory.EXTERNAL, null, null, "LATEST", PageRequest.of(0, 10));
        assertThat(listing.getContent()).hasSize(1);
        assertThat(listing.getContent().getFirst().activityId()).isEqualTo(id);
        var detail = service.getActivityDetail(authorId, id);
        assertThat(activityTags.findTagsForDetail(id)).extracting(tag -> tag.id()).containsExactly(tagId);
        assertThat(detail.activity().getApplyEndAt()).isEqualTo(Instant.parse("2030-10-30T09:00:00Z"));
        assertThat(detail.author().userId()).isEqualTo(authorId);
        assertThat(activities.findById(id).orElseThrow().getViewCount()).isZero();
        var response = readAsAuthor("/api/activity/" + id);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(activities.findById(id).orElseThrow().getViewCount()).isZero();
        assertThat(response.getBody().at("/data/activity/viewCount").asLong()).isZero();
        assertThat(response.getBody().at("/data/activity/thumbnailUrl").asText()).startsWith("https://cdn.camnect.site/");
        String key = activities.findById(id).orElseThrow().getThumbnailKey();
        assertThat(Files.exists(Path.of("build/test-uploads").resolve(key))).isTrue();
        assertThat(post(payload(1)).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
        var changed = payload(2);
        changed.put("content", "접수 일정 변경");
        assertThat(post(changed).getBody().at("/data/status").asText()).isEqualTo("UPDATED");
        assertThat(activities.count()).isEqualTo(1);
        assertThat(activities.findById(id).orElseThrow().getContext()).isEqualTo("접수 일정 변경");
        assertThat(activities.findById(id).orElseThrow().getThumbnailKey()).isEqualTo(key);
        assertThat(post(payload(1)).getBody().at("/data/status").asText()).isEqualTo("STALE");
    }

    @Test void rejectsDisabledForgedExpiredAndMalformedUploads() throws Exception {
        assertThat(http.getForEntity("/api/activity", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity(ActivityImportAuth.PATH + "/other", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(payload(1), "wrong-secret-key", Instant.now().getEpochSecond()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(payload(1), SECRET, 0).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        when(properties.enabled()).thenReturn(false);
        assertThat(post(payload(1)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        when(properties.enabled()).thenReturn(true);
        var invalid = payload(1);
        invalid.put("thumbnail", Map.of("contentType", "image/png", "sha256", "0".repeat(64), "base64", "AAAA"));
        assertThat(post(invalid).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(activities.count()).isZero();
    }

    @Test void simultaneousRetriesCreateExactlyOneActivity() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> post(payload(1)));
            var second = pool.submit(() -> post(payload(1)));
            assertThat(first.get(30, TimeUnit.SECONDS).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(second.get(30, TimeUnit.SECONDS).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        assertThat(activities.count()).isEqualTo(1);
        assertThat(imports.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void untaggedJobIsOnlyVisibleToAdminsUntilTagsArrive(long revision) throws Exception {
        long memberId = createUser(UserRole.USER);
        long adminId = createUser(UserRole.ADMIN);
        var feed = payload(1);
        feed.remove("tagIds");
        var received = post(feed);
        assertThat(received.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(received.getBody().at("/data/status").asText()).isEqualTo("CREATED");
        long id = received.getBody().at("/data/activityId").asLong();
        feed.put("tagIds", List.of());
        assertThat(post(feed).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
        assertThat(activityTags.findTagsForDetail(id)).isEmpty();

        String list = "/api/activity?category=EXTERNAL&size=1";
        String detail = "/api/activity/" + id;
        assertOnlyActivities(http.getForEntity("/api/activity", JsonNode.class));
        assertOnlyActivities(readAs(memberId, UserRole.USER, list));
        assertOnlyActivities(readAs(adminId, UserRole.ADMIN, list), id);
        assertActivityNotFound(http.getForEntity(detail, JsonNode.class));
        assertActivityNotFound(readAs(memberId, UserRole.USER, detail));
        assertThat(readAs(adminId, UserRole.ADMIN, detail).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(service.getHomeContests(1).items()).isEmpty();

        var enriched = post(payload(revision));
        assertThat(enriched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(enriched.getBody().at("/data/status").asText()).isEqualTo(revision == 1 ? "UNCHANGED" : "UPDATED");
        assertThat(enriched.getBody().at("/data/activityId").asLong()).isEqualTo(id);
        assertThat(activityTags.findTagsForDetail(id)).extracting(tag -> tag.id()).containsExactly(tagId);
        assertThat(activities.count()).isOne();
        assertThat(imports.count()).isOne();
        assertOnlyActivities(http.getForEntity(list, JsonNode.class), id);
        assertOnlyActivities(readAs(memberId, UserRole.USER, list + "&tagIds=" + tagId), id);
        assertThat(http.getForEntity(detail, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        var visible = readAs(memberId, UserRole.USER, detail);
        assertThat(visible.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(visible.getBody().at("/data/activity/activityId").asLong()).isEqualTo(id);
        assertThat(service.getHomeContests(1).items()).extracting(item -> item.contestId()).containsExactly(id);
    }

    @Test void untaggedStudentNoticeAndDirectPostKeepTheirPlacesInThePublicList() throws Exception {
        var feed = payload(1);
        feed.remove("thumbnail");
        feed.remove("tagIds");
        String path = ActivityImportAuth.STUDENT_PATH;
        var notice = postTo(feed, SECRET, Instant.now().getEpochSecond(), path, path);
        assertThat(notice.getStatusCode()).isEqualTo(HttpStatus.OK);
        long noticeId = notice.getBody().at("/data/activityId").asLong();
        var direct = service.createAdmin(authorId, new AdminActivityRequest(
                ActivityCategory.EXTERNAL, (String) feed.get("title"), List.of(), null, null, null, null, null,
                "https://job.konkuk.ac.kr/bbs/job/4084/1210911/artclView.do", null, null, (String) feed.get("content")));
        assertThat(post(feed).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(activities.count()).isEqualTo(3);
        assertThat(imports.count()).isEqualTo(2);
        assertThat(activityTags.count()).isZero();

        assertOnlyActivities(http.getForEntity("/api/activity?category=EXTERNAL&size=2", JsonNode.class),
                noticeId, direct.activityId());
        for (long id : List.of(noticeId, direct.activityId())) {
            assertThat(http.getForEntity("/api/activity/" + id, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        var contests = service.getHomeContests(2);
        assertThat(contests.hasMore()).isFalse();
        assertThat(contests.items()).extracting(item -> item.contestId())
                .containsExactlyInAnyOrder(noticeId, direct.activityId());
    }

    @Test void hiddenJobAllowsReadOnlyInspectionWithoutViewsOrBookmarks() throws Exception {
        long member = createUser(UserRole.USER);
        var feed = payload(1);
        feed.remove("tagIds");
        long id = post(feed).getBody().at("/data/activityId").asLong();
        String path = "/api/activity/" + id;
        assertActivityNotFound(http.getForEntity(path + "/comments", JsonNode.class));
        assertActivityNotFound(readAs(member, UserRole.USER, path + "/comments"));
        assertActivityNotFound(requestAs(member, UserRole.USER, path + "/views", HttpMethod.POST));
        assertActivityNotFound(requestAs(member, UserRole.USER, path + "/bookmark", HttpMethod.POST));
        assertActivityNotFound(requestAs(member, UserRole.USER, path, HttpMethod.DELETE));
        assertThat(readAsAuthor(path + "/comments").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(requestAs(authorId, UserRole.ADMIN, path + "/views", HttpMethod.POST)
                .getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(activities.findById(id).orElseThrow().getViewCount()).isZero();
        assertThat(requestAs(authorId, UserRole.ADMIN, path, HttpMethod.DELETE).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(activities.findById(id)).isEmpty();
        assertThat(post(payload(2)).getBody().at("/data/status").asText()).isEqualTo("DELETED");
    }

    @Test void acceptsFiveActiveTagsAndRejectsSix() throws Exception {
        var category = tags.findById(tagId).orElseThrow().getCategory();
        List<Long> ids = new ArrayList<>(List.of(tagId));
        for (int index = 1; index < 6; index++) {
            ids.add(tags.save(Tag.builder().category(category).name("분야 " + index).build()).getId());
        }
        var feed = payload(1);
        feed.put("tagIds", ids);
        assertThat(post(feed).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(imports.count()).isZero();
        var five = ids.subList(0, 5);
        feed.put("tagIds", five);
        var result = post(feed);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        long id = result.getBody().at("/data/activityId").asLong();
        assertThat(activityTags.findTagsForDetail(id)).extracting(tag -> tag.id())
                .containsExactlyInAnyOrderElementsOf(five);
    }

    @Test void signedJobMapsHistoricalIdsAndKeepsOneRowPerCanonicalTag() throws Exception {
        var categoryId = tags.findById(tagId).orElseThrow().getCategory().getId();
        var canonical = List.of(112L, 117L, 118L, 122L);
        for (long id : canonical) {
            if (!tags.existsById(id))
                jdbc.update("insert into tags(tag_id, tag_category_id, name, active, created_at) " +
                        "values (?, ?, ?, true, current_timestamp)", id, categoryId, "canonical " + id);
        }
        var feed = payload(1);
        feed.put("tagIds", List.of(84L, Long.MAX_VALUE));
        assertThat(post(feed).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(imports.count()).isZero();
        feed.put("tagIds", List.of(84L, 118L, 19L, 85L, 90L));
        var first = post(feed);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        long activityId = first.getBody().at("/data/activityId").asLong();
        assertThat(activityTags.findTagsForDetail(activityId)).extracting(tag -> tag.id())
                .containsExactlyInAnyOrderElementsOf(canonical);
        assertThat(post(feed).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
        feed.put("contentHash", "c".repeat(64));
        assertThat(post(feed).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        feed.remove("thumbnail");
        String studentPath = ActivityImportAuth.STUDENT_PATH;
        assertThat(postTo(feed, SECRET, Instant.now().getEpochSecond(), studentPath, studentPath).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(imports.count()).isOne();
    }

    @Test void duplicateInactiveOrUnknownTagsAreRejected() throws Exception {
        var feed = payload(1);
        for (var ids : List.of(List.of(Long.MAX_VALUE), List.of(tagId, tagId))) {
            feed.put("tagIds", ids);
            assertThat(post(feed).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> tags.findById(tagId).orElseThrow().deactivate());
        assertThat(post(payload(1)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(activities.count()).isZero();
        assertThat(imports.count()).isZero();
        assertThat(activityTags.count()).isZero();
        assertOnlyActivities(readAsAuthor("/api/activity?category=EXTERNAL&size=20"));
        assertActivityNotFound(readAsAuthor("/api/activity/" + Long.MAX_VALUE));
    }

    @Test void laterSourceRevisionPreservesExistingTagSet() throws Exception {
        long id = post(payload(1)).getBody().at("/data/activityId").asLong();
        var next = payload(2);
        var category = tags.findById(tagId).orElseThrow().getCategory();
        long second = tags.save(Tag.builder().category(category).name("다른 직무").build()).getId();
        next.put("tagIds", List.of(second));
        next.put("title", "Revised opening");
        next.put("contentHash", "b".repeat(64));
        assertThat(post(next).getBody().at("/data/status").asText()).isEqualTo("UPDATED");
        assertThat(activityTags.findTagsForDetail(id)).extracting(tag -> tag.id()).containsExactly(tagId);
    }

    @Test void manualTagAddedToPreviouslyUntaggedJobPreventsSubsequentOverwrite() throws Exception {
        var first = payload(1);
        first.put("tagIds", List.of());
        long id = post(first).getBody().at("/data/activityId").asLong();
        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> activityTags.save(
                CamNecT.server.domain.activity.model.external_activity.ExternalActivityTag.builder()
                        .activity(activities.getReferenceById(id)).tag(tags.getReferenceById(tagId)).build()));
        assertOnlyActivities(http.getForEntity("/api/activity", JsonNode.class), id);
        assertThat(http.getForEntity("/api/activity/" + id, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        var changed = payload(2);
        changed.put("title", "Changed at source");
        changed.put("contentHash", "c".repeat(64));
        assertThat(post(changed).getBody().at("/data/status").asText()).isEqualTo("MANUAL_OVERRIDE");
        assertThat(activities.findById(id).orElseThrow().getTitle()).isEqualTo(first.get("title"));
    }

    @Test void preservesManualTagEditsAndRejectsLegacyWriter() throws Exception {
        String legacy = "/api/internal/activity-imports/konkuk-job";
        assertThat(postTo(payload(1), SECRET, Instant.now().getEpochSecond(), legacy, legacy)
                .getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(post(payload(1)).getStatusCode()).isEqualTo(HttpStatus.OK);
        long id = imports.findAll().getFirst().getActivityId();
        activityTags.deleteAll();
        assertThat(readAsAuthor("/api/activity/" + id).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertOnlyActivities(readAsAuthor("/api/activity?category=EXTERNAL&size=20"), id);
        assertActivityNotFound(http.getForEntity("/api/activity/" + id, JsonNode.class));
        assertOnlyActivities(http.getForEntity("/api/activity", JsonNode.class));
        assertThat(post(payload(2)).getBody().at("/data/status").asText()).isEqualTo("MANUAL_OVERRIDE");
    }

    @Test void doesNotOverwriteManualChangesOrRecreateDeletedActivities() throws Exception {
        long id = post(payload(1)).getBody().at("/data/activityId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> activities.findById(id).orElseThrow().close());
        assertThat(post(payload(2)).getBody().at("/data/status").asText()).isEqualTo("MANUAL_OVERRIDE");
        activityTags.deleteAll();
        activities.deleteById(id);
        assertThat(post(payload(3)).getBody().at("/data/status").asText()).isEqualTo("DELETED");
        assertThat(activities.count()).isZero();
    }

    @Test void missingDatesStillPublishAndExpiredDatesAreClosed() throws Exception {
        var unknown = payload(1);
        unknown.remove("applyEndDate"); unknown.remove("applyEndAt"); unknown.remove("thumbnail");
        long id = post(unknown).getBody().at("/data/activityId").asLong();
        assertThat(activities.findById(id).orElseThrow().getApplyEndDate()).isNull();
        var expired = payload(2);
        expired.put("applyEndDate", "2020-10-30"); expired.put("applyEndAt", "2020-10-30T18:00:00+09:00");
        post(expired);
        assertThat(activities.findById(id).orElseThrow().getStatus().name()).isEqualTo("CLOSED");
    }

    @Test void expiryWorksWithoutSourceReplayAndRemainsManaged() throws Exception {
        var original = payload(1);
        long id = post(original).getBody().at("/data/activityId").asLong();
        String source = "KONKUK_JOB_4084#1210911";
        Instant before = Instant.parse("2030-10-30T08:59:59Z");
        Instant boundary = Instant.parse("2030-10-30T09:00:00Z");
        assertThat(importService.expireImported(source, before)).isFalse();
        assertThat(imports.findExpiredCandidates("", boundary, LocalDate.of(2030, 10, 30), PageRequest.of(0, 100)))
                .containsExactly(source);
        assertThat(importService.expireImported(source, boundary)).isTrue();
        assertThat(importService.expireImported(source, boundary)).isFalse();
        assertThat(activities.findById(id).orElseThrow().getStatus().name()).isEqualTo("CLOSED");
        assertThat(post(original).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
        var extension = payload(2);
        extension.put("applyEndDate", "2032-10-30");
        extension.put("applyEndAt", "2032-10-30T18:00:00+09:00");
        assertThat(post(extension).getBody().at("/data/status").asText()).isEqualTo("UPDATED");
        assertThat(activities.findById(id).orElseThrow().getStatus().name()).isEqualTo("OPEN");
    }

    @Test void dateOnlyExpiresAtKoreanMidnightAndUnknownDatesStayUnchanged() throws Exception {
        var dateOnly = payload(1);
        dateOnly.remove("applyEndAt");
        post(dateOnly);
        String source = "KONKUK_JOB_4084#1210911";
        assertThat(importService.expireImported(source, Instant.parse("2030-10-30T14:59:59Z"))).isFalse();
        assertThat(importService.expireImported(source, Instant.parse("2030-10-30T15:00:00Z"))).isTrue();
        var unknown = payload(2);
        unknown.remove("applyEndDate"); unknown.remove("applyEndAt");
        unknown.put("applyStartDate", "2026-10-19");
        post(unknown);
        assertThat(importService.expireImported(source, Instant.parse("2035-01-01T00:00:00Z"))).isFalse();
        var activity = activities.findById(imports.findById(source).orElseThrow().getActivityId()).orElseThrow();
        assertThat(activity.getApplyStartDate()).isEqualTo(LocalDate.of(2026, 10, 19));
        assertThat(activity.getApplyEndDate()).isNull();
        assertThat(activity.getStatus().name()).isEqualTo("OPEN");
    }

    @Test void expiryDoesNotOverwriteManualEditsOrDeletedActivities() throws Exception {
        long id = post(payload(1)).getBody().at("/data/activityId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                activities.findByIdForUpdate(id).orElseThrow().updateThumbnailKey("manually-edited.png"));
        String source = "KONKUK_JOB_4084#1210911";
        assertThat(importService.expireImported(source, Instant.parse("2031-01-01T00:00:00Z"))).isFalse();
        assertThat(activities.findById(id).orElseThrow().getStatus().name()).isEqualTo("OPEN");
        assertThat(post(payload(2)).getBody().at("/data/status").asText()).isEqualTo("MANUAL_OVERRIDE");
        activityTags.deleteAll();
        activities.deleteById(id);
        assertThat(importService.expireImported(source, Instant.parse("2031-01-01T00:00:00Z"))).isFalse();
        assertThat(imports.findById(source)).isPresent();
    }

    @Test void concurrentExtensionAndExpiryPreserveTheLatestDeadline() throws Exception {
        long id = post(payload(1)).getBody().at("/data/activityId").asLong();
        var extension = payload(2);
        extension.put("applyEndDate", "2032-10-30");
        extension.put("applyEndAt", "2032-10-30T18:00:00+09:00");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var expiry = pool.submit(() -> importService.expireImported("KONKUK_JOB_4084#1210911", Instant.parse("2031-01-01T00:00:00Z")));
            var update = pool.submit(() -> post(extension));
            expiry.get(30, TimeUnit.SECONDS);
            assertThat(update.get(30, TimeUnit.SECONDS).getBody().at("/data/status").asText()).isEqualTo("UPDATED");
        }
        assertThat(activities.findById(id).orElseThrow().getStatus().name()).isEqualTo("OPEN");
        assertThat(post(extension).getBody().at("/data/status").asText()).isEqualTo("UNCHANGED");
    }

    @Test void rejectsInconsistentAndReversedDatesWithoutChangingStoredActivity() throws Exception {
        long id = post(payload(1)).getBody().at("/data/activityId").asLong();
        var invalid = payload(2);
        invalid.put("applyStartDate", "2031-01-01");
        assertThat(post(invalid).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        invalid = payload(2);
        invalid.remove("applyEndDate");
        assertThat(post(invalid).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        invalid = payload(2);
        invalid.put("applyEndAt", "2030-10-31T18:00:00+09:00");
        assertThat(post(invalid).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(activities.findById(id).orElseThrow().getApplyEndDate()).isEqualTo(LocalDate.of(2030, 10, 30));
    }

    @Test void activeCamnectCanAuthorSignedImportsWithoutAdminPermissions() throws Exception {
        jdbc.update("update users set role = 'USER' where user_id = ?", authorId);
        assertThat(post(payload(1)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(imports.count()).isZero();

        jdbc.update("update users set username = 'camnect' where user_id = ?", authorId);
        when(properties.authorUserId()).thenReturn(null);
        when(properties.authorUsername()).thenReturn("camnect");
        assertThat(post(payload(1), "wrong-secret-key", Instant.now().getEpochSecond()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(readAsAuthor("/api/admin/verification/documents").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        var response = post(payload(1));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        long id = response.getBody().at("/data/activityId").asLong();
        assertThat(service.getActivityDetail(authorId, id).author().userId()).isEqualTo(authorId);

        var student = payload(1);
        student.remove("thumbnail");
        student.remove("tagIds");
        var studentPath = ActivityImportAuth.STUDENT_PATH;
        assertThat(postTo(student, SECRET, Instant.now().getEpochSecond(), studentPath, studentPath).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(imports.count()).isEqualTo(2);
        assertThat(importService.expireImported("KONKUK_JOB_4084#1210911", Instant.parse("2031-01-01T00:00:00Z")))
                .isTrue();
        assertThat(users.findById(authorId).orElseThrow().getRole()).isEqualTo(UserRole.USER);

        jdbc.update("update users set status = 'SUSPENDED' where user_id = ?", authorId);
        assertThat(post(payload(2)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CRAWLER_LIVE_CAPTURE", matches = "true")
    void actualPythonPublisherUploadsCapturedArticlesWithOptionalTags() throws Exception {
        // Seed the active catalog exposed after the historical reader IDs were merged.
        long category = tags.findById(tagId).orElseThrow().getCategory().getId();
        var runtime = Path.of(Objects.requireNonNull(System.getenv("CAMNECT_TEST_READER_PATH"),
                "Set CAMNECT_TEST_READER_PATH to the extracted production crawler runtime"));
        com.fasterxml.jackson.databind.JsonNode dictionary;
        try (var archive = new java.util.zip.ZipFile(runtime.resolve("releases/camnect-v1.3.1.zip").toFile())) {
            dictionary = mapper.readTree(archive.getInputStream(archive.getEntry("frozen/model2/dictionary.json")));
        }
        dictionary.fields().forEachRemaining(tag -> jdbc.update(
                "MERGE INTO tags (tag_id,name,tag_category_id,active,created_at) KEY(tag_id) VALUES (?,?,?,true,CURRENT_TIMESTAMP)",
                ReaderTagIds.canonicalId(Long.parseLong(tag.getKey())), tag.getValue().asText(), category));
        Path capture = Path.of(System.getenv().getOrDefault("CAMNECT_TEST_CAPTURE_DIR", "crawlers/konkuk-job/data/smoke"));
        var builder = new ProcessBuilder(System.getenv().getOrDefault("CAMNECT_TEST_PYTHON",
                "crawlers/konkuk-job/.venv/Scripts/python.exe"), "-m", "konkuk_job", "--data-dir",
                capture.toString(),
                "--publish-only", "--max-articles", "49", "--allow-local-api");
        builder.environment().put("PYTHONPATH", runtime.toAbsolutePath().toString());
        builder.environment().put("JOB_TAG_PUBLICATION_MODE", "tagged");
        builder.environment().put("CAMNECT_API_BASE_URL", "http://127.0.0.1:" + port);
        builder.environment().put("CAMNECT_IMPORT_SECRET", SECRET);
        builder.redirectErrorStream(true);
        builder.redirectOutput(Path.of("build/crawler-live-publication.log").toFile());
        var process = builder.start();
        assertThat(process.waitFor(180, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).withFailMessage(Files.readString(Path.of("build/crawler-live-publication.log"))).isZero();
        var log = Path.of("build/crawler-live-publication.log");
        JsonNode results = mapper.readTree(Files.readAllLines(log).getFirst()).get("publicationResults");
        int created = results.path("CREATED").asInt();
        assertThat(created).isPositive();
        assertThat(created).isEqualTo(49);
        assertThat(imports.count()).isEqualTo(created);
        assertThat(activities.count()).isEqualTo(created);
        assertThat(service.getActivities(authorId, ActivityCategory.EXTERNAL, null, null, "LATEST", PageRequest.of(0, 100)).getContent()).hasSize(created);
        var listed = readAsAuthor("/api/activity?category=EXTERNAL&size=100");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().at("/data/content").size()).isEqualTo(created);
        for (var item : activities.findAll()) {
            assertThat(service.getActivityDetail(authorId, item.getActivityId()).activity().getOfficialUrl()).contains("job.konkuk.ac.kr");
        }
        int withTags = 0;
        int aliases = 0;
        for (var entry : imports.findAll()) {
            String article = entry.getSourceId().substring("KONKUK_JOB_4084#".length());
            Path directory = capture.resolve("tag-decisions/4084/v1.3.1").resolve(article);
            String version = (entry.getSourceRevision() / 1000) + "-";
            List<Path> matches;
            try (var files = Files.list(directory)) {
                matches = files.filter(file -> file.getFileName().toString().startsWith(version)).toList();
            }
            assertThat(matches).as("reader receipt for %s", article).hasSize(1);
            var decision = mapper.readTree(matches.getFirst().toFile());
            assertThat(decision.path("articleId").asText()).isEqualTo(article);
            var rawIds = decision.at("/result/assigned_tag_ids");
            assertThat(rawIds.isArray()).isTrue();
            Set<Long> expected = new LinkedHashSet<>();
            for (var raw : rawIds) {
                long active = ReaderTagIds.canonicalId(raw.longValue());
                expected.add(active);
                if (active != raw.longValue()) aliases++;
            }
            if (!expected.isEmpty()) withTags++;
            assertThat(activityTags.findTagsForDetail(entry.getActivityId())).as("stored tags for %s", article)
                    .extracting(tag -> tag.id()).containsExactlyInAnyOrderElementsOf(expected);
        }
        assertThat(withTags).isBetween(1, created - 1);
        assertThat(aliases).isPositive();
        // A complete second delivery must be idempotent through the real HTTP boundary.
        process = builder.start();
        assertThat(process.waitFor(180, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        assertThat(activities.count()).isEqualTo(created);
        assertThat(mapper.readTree(Files.readAllLines(log).getFirst()).at("/publicationResults/UNCHANGED").asInt()).isEqualTo(created);
    }
}
