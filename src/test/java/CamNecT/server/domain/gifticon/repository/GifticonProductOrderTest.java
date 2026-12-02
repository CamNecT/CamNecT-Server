package CamNecT.server.domain.gifticon.repository;

import CamNecT.server.domain.gifticon.model.GifticonProduct;
import CamNecT.server.global.common.config.QuerydslConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@Import(QuerydslConfig.class)
class GifticonProductOrderTest {

    @Autowired GifticonProductRepository products;

    @Test
    void popularOrderGroupsActiveProductsByPriceBeforeScoreAndId() {
        add("low", 10000, 0, true);
        add("low-new", 7000, 0, true);
        add("mid", 10001, 5, true);
        add("mid-priority", 19999, 10, true);
        add("high", 20000, 100, true);
        add("inactive", 100, 100, false);

        assertThat(products.findActiveInPopularOrder()).extracting(GifticonProduct::getVendorProductCode)
                .containsExactly("low-new", "low", "mid-priority", "mid", "high");
    }

    private void add(String code, int price, int score, boolean active) {
        products.save(GifticonProduct.builder()
                .vendorProductCode(code).brandName("brand").productName(code).imageUrl("image.jpg")
                .pricePoints(price).sortScore(score).isActive(active).build());
    }
}
