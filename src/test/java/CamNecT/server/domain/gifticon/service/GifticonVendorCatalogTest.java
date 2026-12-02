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

    @Test void aSlowStreamingResponseStopsWithinTheWholeRequestDeadline() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/product/v1/productList", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                for (int i = 0; i < 50; i++) {
                    exchange.getResponseBody().write(' ');
                    exchange.getResponseBody().flush();
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        });
        server.start();
        try {
            var client = new GifticonVendorClientImpl(new com.fasterxml.jackson.databind.ObjectMapper(), 1000, 250);
            var fields = java.util.Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort(),
                    "mid", "merchant", "cipher", "AES/ECB/PKCS5Padding", "secretKey", "local-test-key");
            fields.forEach((name, value) -> org.springframework.test.util.ReflectionTestUtils.setField(client, name, value));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                    () -> assertThatThrownBy(client::fetchProducts).isInstanceOf(CustomException.class));
        } finally {
            server.stop(0);
        }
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
