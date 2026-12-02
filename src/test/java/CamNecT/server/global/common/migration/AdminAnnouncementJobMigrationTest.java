package CamNecT.server.global.common.migration;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.sql.DriverManager;
import static org.assertj.core.api.Assertions.*;

class AdminAnnouncementJobMigrationTest {
    @Test void oneRecipientCanOnlyBeRecordedOncePerAnnouncement() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:announcement-migration;MODE=MySQL");
             var statement = connection.createStatement()) {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V35_5__Admin_announcement_job_recipients.sql"));
            statement.executeUpdate("INSERT INTO admin_announcement_jobs VALUES ('job', 'request', 0)");
            String add = "INSERT INTO admin_announcement_recipients(job_key, recipient_id, processed) VALUES ('job', 7, false)";
            assertThat(statement.executeUpdate(add)).isOne();
            assertThatExceptionOfType(java.sql.SQLException.class).isThrownBy(() -> statement.executeUpdate(add));
        }
    }
}
