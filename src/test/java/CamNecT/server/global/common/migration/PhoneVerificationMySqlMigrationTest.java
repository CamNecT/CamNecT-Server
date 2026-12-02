package CamNecT.server.global.common.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "PHONE_MYSQL_MIGRATION_URL", matches = ".+")
class PhoneVerificationMySqlMigrationTest {
    @Test
    void migratesRealMainSchemaAndPreservesExistingData() throws Exception {
        String url = System.getenv("PHONE_MYSQL_MIGRATION_URL");
        String user = System.getenv("PHONE_MYSQL_USERNAME");
        String password = System.getenv("PHONE_MYSQL_PASSWORD");
        Flyway.configure().dataSource(url, user, password).target("20").load().migrate();
        try (var connection = DriverManager.getConnection(url, user, password);
             var sql = connection.createStatement()) {
            sql.execute("INSERT INTO users (user_id,created_at,updated_at,email,name,password_hash,role,status,username) "
                    + "VALUES (9001,NOW(),NOW(),'existing@example.com','Test','unused','USER','ACTIVE','phone-migration-test')");
            sql.execute("INSERT INTO gifticon_products (product_id,brand_name,created_at,updated_at,image_url,is_active,price_points,product_name,vendor_product_code) "
                    + "VALUES (9001,'Test',NOW(),NOW(),'test',1,1000,'Test','phone-migration-test')");
            sql.execute("INSERT INTO gifticon_purchases (purchase_id,buyer_email,buyer_name,client_request_id,quantity,recipient_email,requested_at,total_price_points,unit_price_points,product_id,user_id) "
                    + "VALUES (9001,'existing@example.com','Test','phone-migration-test',1,'recipient@example.com',NOW(),1000,1000,9001,9001)");
        }
        var phoneMigrations = Flyway.configure().dataSource(url, user, password).target("22").load();
        assertThat(phoneMigrations.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(phoneMigrations.info().current().getVersion().getVersion()).isEqualTo("22");

        Flyway.configure().dataSource(url, user, password).target("35.4").load().migrate();
        try (var connection = DriverManager.getConnection(url, user, password);
             var sql = connection.createStatement()) {
            sql.execute("INSERT IGNORE INTO boards (code,name) VALUES ('INFO','Info')");
            sql.execute("""
                    INSERT INTO posts (post_id,access_type,context,created_at,is_anonymous,status,title,updated_at,board_id,user_id)
                    SELECT 9010,'FREE','body',NOW(),0,'PUBLISHED','legacy views',NOW(),board_id,9001
                    FROM boards WHERE code='INFO'
                    """);
            sql.execute("""
                    INSERT INTO post_stats (post_id,bookmark_count,comment_count,created_at,hot_score,last_activity_at,
                                            like_count,like_rewarded_3,root_comment_count,view_count)
                    VALUES (9010,0,0,NOW(),45,NOW(),0,0,0,45)
                    """);
            sql.execute("INSERT INTO post_viewers (post_id,user_id,last_viewed_on) VALUES (9010,9001,'2025-01-15')");
        }

        var flyway = Flyway.configure().dataSource(url, user, password).load();
        flyway.migrate();
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        try (var connection = DriverManager.getConnection(url, user, password);
             var sql = connection.createStatement()) {
            try (var row = sql.executeQuery("""
                    SELECT v.last_counted_at, s.view_count, s.hot_score FROM post_viewers v
                    JOIN post_stats s ON s.post_id = v.post_id WHERE v.post_id=9010 AND v.user_id=9001
                    """)) {
                assertThat(row.next()).isTrue();
                assertThat(row.getObject(1, java.time.LocalDateTime.class))
                        .isEqualTo(java.time.LocalDateTime.parse("2025-01-15T14:59:59.999999"));
                assertThat(row.getLong(2)).isEqualTo(45);
                assertThat(row.getLong(3)).isEqualTo(45);
            }
            try (var row = sql.executeQuery("SELECT email,phone_num,phone_verified_at FROM users WHERE user_id=9001")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString(1)).isEqualTo("existing@example.com");
                assertThat(row.getString(2)).isNull();
                assertThat(row.getTimestamp(3)).isNull();
            }
            try (var row = sql.executeQuery("SELECT recipient_email,buyer_phone,recipient_phone,total_price_points FROM gifticon_purchases WHERE purchase_id=9001")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString(1)).isEqualTo("recipient@example.com");
                assertThat(row.getString(2)).isNull();
                assertThat(row.getString(3)).isNull();
                assertThat(row.getInt(4)).isEqualTo(1000);
            }
            assertThatThrownBy(() -> sql.execute("UPDATE users SET phone_verified_at=NOW() WHERE user_id=9001"))
                    .isInstanceOf(SQLException.class);
            try (var row = sql.executeQuery("SELECT send_count FROM phone_sms_quotas WHERE quota_key='lock'")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).isZero();
            }
        }
    }
}
