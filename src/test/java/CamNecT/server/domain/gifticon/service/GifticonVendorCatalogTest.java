package CamNecT.server.domain.gifticon.service;

import CamNecT.server.domain.gifticon.service.GifticonVendorClientImpl.ProductListResponse;
import CamNecT.server.global.common.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class GifticonVendorCatalogTest {
    private ProductListResponse response(String... flags) {
        var response = new ProductListResponse();
        response.result = new ProductListResponse.Result();
        response.result.returnCode = "S0000";
        var rows = new java.util.ArrayList<ProductListResponse.Item>();
        for (String flag : flags) {
            var row = new ProductListResponse.Item();
            row.goodsId = "item-" + rows.size();
            row.goodsName = "상품";
            row.brand = "브랜드";
            row.salePrice = 100;
            row.goodsImg = "img";
            row.displayYN = flag;
            rows.add(row);
        }
        response.productList = rows;
        return response;
    }

    @Test void authoritativeHiddenRowsCanDeactivateAllProducts() {
        assertThat(GifticonVendorClientImpl.visibleProducts(response("N", "n"))).isEmpty();
        assertThat(GifticonVendorClientImpl.visibleProducts(response("N", "Y"))).hasSize(1);
    }

    @Test void incompleteOrAmbiguousResponsesNeverDeactivateProducts() {
        var absent = response("Y");
        absent.productList = null;
        var failed = response("N");
        failed.result.returnCode = "ERROR";
        var duplicate = response("Y", "N");
        duplicate.productList.get(1).goodsId = duplicate.productList.get(0).goodsId;
        for (var invalid : List.of(absent, failed, duplicate, response(), response("N", "?"))) {
            assertThatThrownBy(() -> GifticonVendorClientImpl.visibleProducts(invalid)).isInstanceOf(CustomException.class);
        }
    }
}
