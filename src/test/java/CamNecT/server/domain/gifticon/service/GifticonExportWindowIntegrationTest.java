package CamNecT.server.domain.gifticon.service;

import CamNecT.server.domain.gifticon.model.GifticonExportBatch;
import CamNecT.server.domain.gifticon.model.GifticonProduct;
import CamNecT.server.domain.gifticon.repository.*;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.common.config.QuerydslConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(showSql = false, properties = "spring.datasource.name=gifticon-export-window-test")
@org.springframework.test.annotation.DirtiesContext
@org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase(
        replace = org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase.Replace.NONE)
@Import(QuerydslConfig.class)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class GifticonExportWindowIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired GifticonPurchaseRepository purchases;
    @Autowired GifticonExportBatchRepository batches;
    @Autowired GifticonProductRepository products;
    @Autowired UserRepository users;

    @Test void resumesOneThousandAndOneOrdersWithoutAbsorbingLaterOrders() {
        var user = users.save(Users.builder().username("window-test").name("구매자").passwordHash("unused").build());
        var product = products.save(GifticonProduct.builder().vendorProductCode("window-test").productName("상품")
                .brandName("브랜드").imageUrl("img").pricePoints(1).build());
        String insert = """
                INSERT INTO gifticon_purchases(user_id, product_id, quantity, unit_price_points, total_price_points, buyer_name, requested_at)
                SELECT ?, ?, 1, 1, 1, 'buyer', CURRENT_TIMESTAMP FROM SYSTEM_RANGE(1, ?)
                """;
        jdbc.update(insert, user.getUserId(), product.getId(), 1001);
        var tx = new TransactionTemplate(manager);
        var service = service();
        var cutoff = tx.execute(status -> service.openExportWindow());
        var first = tx.execute(status -> service.exportRequestedPurchasesToXlsx(cutoff));
        assertThat(first.getItemCount()).isEqualTo(500);
        jdbc.update(insert, user.getUserId(), product.getId(), 1);
        var restarted = service();
        assertThat(restarted.currentExportWindow()).isEqualTo(cutoff);
        var second = tx.execute(status -> restarted.exportRequestedPurchasesToXlsx(cutoff));
        var third = tx.execute(status -> restarted.exportRequestedPurchasesToXlsx(cutoff));
        assertThat(second.getItemCount()).isEqualTo(500);
        assertThat(third.getItemCount()).isOne();
        GifticonExportBatch exhausted = tx.execute(status -> restarted.exportRequestedPurchasesToXlsx(cutoff));
        assertThat(exhausted).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gifticon_purchases WHERE export_batch_id IS NULL", Integer.class))
                .isOne();
        assertThat(tx.execute(status -> restarted.openExportWindow()).longValue()).isGreaterThan(cutoff);
    }

    @Test void catalogChangeWaitsUntilThePurchaseSnapshotIsCommitted() throws Exception {
        var product = products.save(GifticonProduct.builder().vendorProductCode("lock-test").productName("상품")
                .brandName("브랜드").imageUrl("img").pricePoints(900).build());
        var tx = new TransactionTemplate(manager);
        var reading = new java.util.concurrent.CountDownLatch(1);
        var writing = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var confirming = threads.submit(() -> tx.execute(status -> {
                var locked = products.findForPurchase(product.getId()).orElseThrow();
                reading.countDown();
                try {
                    if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return locked.getPricePoints();
            }));
            assertThat(reading.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var change = threads.submit(() -> tx.execute(status -> {
                writing.countDown();
                return jdbc.update("UPDATE gifticon_products SET price_points = 1200 WHERE product_id = ?", product.getId());
            }));
            try {
                assertThat(writing.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThatExceptionOfType(java.util.concurrent.TimeoutException.class)
                        .isThrownBy(() -> change.get(200, java.util.concurrent.TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            assertThat(confirming.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(900);
            assertThat(change.get(5, java.util.concurrent.TimeUnit.SECONDS)).isOne();
        }
        assertThat(products.findById(product.getId()).orElseThrow().getPricePoints()).isEqualTo(1200);
    }

    private GifticonExportService service() {
        var service = new GifticonExportService(purchases, batches, Clock.systemUTC(), jdbc);
        ReflectionTestUtils.setField(service, "exportDir", "build/test-export");
        return service;
    }
}
