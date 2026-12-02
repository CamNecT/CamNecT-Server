package CamNecT.server.domain.users.controller;

import CamNecT.server.domain.users.model.UserRole;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.jwt.service.TokenSessionService;
import CamNecT.server.global.jwt.util.JwtUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminUserActivityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired JwtUtil jwt;
    @Autowired TokenSessionService sessions;

    @Test
    void adminObservesOnlyTargetAndRefreshDoesNotRecordActivity() throws Exception {
        var member = user(UserRole.USER);
        var admin = session(user(UserRole.ADMIN));
        var memberSession = session(member);
        var path = "/api/admin/users/" + member.getUserId() + "/last-active-date";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", admin.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.lastActiveDate").value(nullValue()))
                .andExpect(jsonPath("$.data.userId").value(member.getUserId()));
        mvc.perform(post("/api/notifications/push/tokens").header("Authorization", memberSession.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                                "deviceId", "test-device", "platform", "WEB", "token", "test-fcm-token"))))
                .andExpect(status().isOk());
        assertThat(users.findById(member.getUserId()).orElseThrow().getLastActiveDate()).isNull();
        var refreshed = mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("refreshToken", memberSession.refresh()))))
                .andExpect(status().isOk()).andReturn().getResponse();
        var access = "Bearer " + mapper.readTree(refreshed.getContentAsByteArray()).at("/data/accessToken").asText();
        String inactive = jwt.generateAccessToken(member.getUserId(), member.getRole(), UUID.randomUUID().toString());
        mvc.perform(get("/api/tags").header("Authorization", "Bearer " + inactive)).andExpect(status().isUnauthorized());
        assertThat(users.findById(member.getUserId()).orElseThrow().getLastActiveDate()).isNull();

        mvc.perform(get("/api/tags").header("Authorization", access)).andExpect(status().isOk());
        var today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        mvc.perform(get(path).header("Authorization", admin.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.lastActiveDate").value(today.toString()));
        mvc.perform(get(path).header("Authorization", access)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users/9223372036854775807/last-active-date").header("Authorization", admin.bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(44401));
    }

    @Test
    void memberReadsAnotherMembersDateWithoutChangingIt() throws Exception {
        var viewer = session(user(UserRole.USER));
        var target = user(UserRole.USER);
        String path = "/api/users/" + target.getUserId() + "/last-active-date";

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", viewer.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value(target.getUserId()))
                .andExpect(jsonPath("$.data.lastActiveDate").value(nullValue()));

        var day = LocalDate.of(2025, 6, 3);
        users.advanceLastActiveDate(target.getUserId(), day);
        mvc.perform(get(path).header("Authorization", viewer.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.lastActiveDate").value(day.toString()));
        assertThat(users.findById(target.getUserId()).orElseThrow().getLastActiveDate()).isEqualTo(day);

        target.withdrawAnonymize("탈퇴한 사용자", "deleted-" + target.getUserId(), null, UserStatus.WITHDRAWN);
        users.saveAndFlush(target);
        mvc.perform(get(path).header("Authorization", viewer.bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(44401));
        mvc.perform(get("/api/users/9223372036854775807/last-active-date").header("Authorization", viewer.bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(44401));
    }

    @Test
    void conditionalWriteSurvivesRetriesAndAStaleAccountSave() {
        var stale = user(UserRole.USER);
        var id = stale.getUserId();
        var date = LocalDate.of(2026, 11, 30);
        assertThat(users.advanceLastActiveDate(id, date)).isOne();
        assertThat(users.advanceLastActiveDate(id, date)).isZero();
        assertThat(users.advanceLastActiveDate(id, date.minusDays(1))).isZero();
        stale.updateName("changed");
        users.saveAndFlush(stale);
        assertThat(users.findById(id).orElseThrow().getLastActiveDate()).isEqualTo(date);
    }

    @Test
    void concurrentFirstRequestsChangeOneRowOnce() throws Exception {
        Long id = user(UserRole.USER).getUserId();
        var date = LocalDate.of(2026, 11, 30);
        var start = new CyclicBarrier(2);
        Callable<Integer> update = () -> {
            start.await(10, TimeUnit.SECONDS);
            return users.advanceLastActiveDate(id, date);
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(update);
            var b = pool.submit(update);
            assertThat(a.get(15, TimeUnit.SECONDS) + b.get(15, TimeUnit.SECONDS)).isOne();
        }
    }

    private Users user(UserRole role) {
        return users.saveAndFlush(Users.builder().username(UUID.randomUUID().toString()).name("test")
                .passwordHash("unused").role(role).status(UserStatus.ACTIVE).build());
    }

    private Session session(Users user) {
        String id = UUID.randomUUID().toString();
        String access = jwt.generateAccessToken(user.getUserId(), user.getRole(), id);
        String refresh = jwt.generateRefreshToken(user.getUserId(), user.getRole(), id);
        sessions.create(user.getUserId(), access, refresh);
        return new Session("Bearer " + access, refresh);
    }

    record Session(String bearer, String refresh) {}
}
