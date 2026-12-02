package CamNecT.server.domain.gifticon.service;

import CamNecT.server.domain.gifticon.model.GifticonProduct;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;

@Component
public class GifticonVendorClientImpl implements GifticonVendorClient {

    private final java.net.http.HttpClient http;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final Duration responseTimeout;
    private final SendBAuthEncoder authEncoder = new SendBAuthEncoder();

    public GifticonVendorClientImpl(com.fasterxml.jackson.databind.ObjectMapper json,
            @Value("${app.gifticon.vendor.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${app.gifticon.vendor.read-timeout-ms:10000}") int readTimeoutMs) {
        if (connectTimeoutMs < 1 || readTimeoutMs < 1) {
            throw new IllegalArgumentException("Gifticon vendor timeouts must be positive");
        }
        this.json = json;
        this.http = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs)).build();
        this.responseTimeout = Duration.ofMillis(readTimeoutMs);
    }

    @Value("${app.gifticon.vendor.base-url:}")
    private String baseUrl;

    @Value("${app.gifticon.vendor.mid:sendbee}")
    private String mid;

    /**
     * 업체에서 주는 “암호화 키”
     * - 길이에 따라 AES/DES 등이 달라질 수 있어서 cipher에 맞춰 동작하도록 구현했습니다.
     */
    @Value("${app.gifticon.vendor.secret-key:}")
    private String secretKey;

    /**
     * 기본은 AES/ECB/PKCS5Padding 으로 잡아두었습니다.
     * 업체 요구가 다르면 yml에서 변경하세요.
     */
    @Value("${app.gifticon.vendor.cipher:AES/ECB/PKCS5Padding}")
    private String cipher;

    /**
     * CBC 계열이면 iv 필요할 수 있습니다(없으면 ECB로 동작).
     */
    @Value("${app.gifticon.vendor.iv:}")
    private String iv;

    @Override
    public List<GifticonProduct.VendorSnapshot> fetchProducts() {
        if (baseUrl == null || baseUrl.isBlank()) throw new CustomException(ErrorCode.INTERNAL_ERROR);

        String url = baseUrl + "/api/product/v1/productList";

        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String authorization;
        try {
            authorization = authEncoder.encode(mid, ts, secretKey, cipher, iv);
        } catch (Exception e) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR, e);
        }

        try {
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                    .timeout(responseTimeout).header("Content-Type", "application/json").header("Authorization", authorization)
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(new ProductListRequest(mid))))
                    .build();
            var pending = http.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            try {
                var response = pending.get(responseTimeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
                if (response.statusCode() != 200) throw new CustomException(ErrorCode.INTERNAL_ERROR);
                return visibleProducts(json.readValue(response.body(), ProductListResponse.class));
            } finally {
                pending.cancel(true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CustomException(ErrorCode.INTERNAL_ERROR, e);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | java.io.IOException e) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR, e);
        }
    }

    static List<GifticonProduct.VendorSnapshot> visibleProducts(ProductListResponse body) {
        if (body == null || body.result == null) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR);
        }
        if (!"S0000".equals(body.result.returnCode)) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR);
        }
        if (body.productList == null || body.productList.isEmpty()) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR);
        }
        var codes = new HashSet<String>();
        for (var row : body.productList) {
            if (row == null || row.goodsId == null || row.goodsId.isBlank() || !codes.add(row.goodsId)
                    || !("Y".equalsIgnoreCase(row.displayYN) || "N".equalsIgnoreCase(row.displayYN))) {
                throw new CustomException(ErrorCode.INTERNAL_ERROR);
            }
            if ("Y".equalsIgnoreCase(row.displayYN) && (row.goodsName == null || row.goodsName.isBlank()
                    || row.brand == null || row.brand.isBlank() || row.goodsImg == null
                    || row.salePrice == null || row.salePrice < 1)) {
                throw new CustomException(ErrorCode.INTERNAL_ERROR);
            }
        }

        return body.productList.stream()
                .filter(i -> "Y".equalsIgnoreCase(i.displayYN))
                .map(i -> new GifticonProduct.VendorSnapshot(
                        i.goodsId,                 // vendorProductCode
                        i.brand,                   // brandName
                        i.goodsName,               // productName
                        i.salePrice,               // pricePoints (1포인트=1원 가정)
                        i.goodsImg,                // imageUrl
                        0                          // sortScore
                ))
                .toList();
    }

    // ===== SendB 요청/응답 DTO =====
    public record ProductListRequest(String mid) {}

    public static class ProductListResponse {
        public Result result;
        public List<Item> productList;

        public static class Result {
            public String returnCode;
        }

        public static class Item {
            public String goodsId;
            public String brand;
            public String goodsName;
            public String goodsImg;
            public Integer salePrice;
            public String displayYN;
            public String description;
        }
    }
}
