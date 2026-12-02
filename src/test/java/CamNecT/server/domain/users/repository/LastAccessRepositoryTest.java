package CamNecT.server.domain.users.repository;

import CamNecT.server.domain.users.model.Users;
import CamNecT.server.global.common.config.QuerydslConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@Import(QuerydslConfig.class)
class LastAccessRepositoryTest {
    @Autowired UserRepository users;
    @Autowired TestEntityManager em;

    @Test
    void recordsUnknownAndOldAccessWithoutMovingTimeBackwards() {
        Users user = users.saveAndFlush(Users.builder().username("access-test").passwordHash("hash").name("Test").build());
        LocalDateTime now = LocalDateTime.of(2026, 1, 2, 3, 4);
        assertThat(users.updateLastAccess(user.getUserId(), now, now.minusMinutes(5))).isEqualTo(1);
        assertThat(users.updateLastAccess(user.getUserId(), now.plusMinutes(1), now.minusMinutes(4))).isZero();
        assertThat(users.updateLastAccess(user.getUserId(), now.minusMinutes(1), now.minusMinutes(6))).isZero();
        assertThat(users.updateLastAccess(user.getUserId(), now.plusMinutes(6), now.plusMinutes(1))).isEqualTo(1);
        user.updateName("Renamed");
        em.flush();
        em.clear();
        assertThat(users.findById(user.getUserId()).orElseThrow().getLastAccessAt()).isEqualTo(now.plusMinutes(6));
    }
}
