package CamNecT.server.domain.community.service;

import CamNecT.server.domain.community.model.enums.BoardCode;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.tag.dto.TagDto;
import CamNecT.server.global.tag.repository.TagRepository;
import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

class PostTagSuggestionServiceTest {
    @Test
    void onlySelectableTagsAreReturnedInReaderOrderAndFailuresDoNotWrite() throws Exception {
        TagRepository tags = mock(TagRepository.class);
        when(tags.findSelectableForPost(anyCollection())).thenReturn(List.of(new TagDto(53L, "백엔드")));
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ObjectMapper json = new ObjectMapper();
        AtomicReference<String> sent = new AtomicReference<>();
        stub.createContext("/suggest", exchange -> {
            try (exchange) {
                byte[] data = """
                        [{"id":1,"evidence":null},{"id":53,"evidence":"개발"},{"id":53,"evidence":"중복"}]
                        """.getBytes(StandardCharsets.UTF_8);
                byte[] request = exchange.getRequestBody().readAllBytes();
                sent.set(new String(request, StandardCharsets.UTF_8));
                if (!String.valueOf(request.length).equals(exchange.getRequestHeaders().getFirst("Content-Length"))) {
                    exchange.sendResponseHeaders(413, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        stub.start();
        var loader = mock(DraftTagImageLoader.class);
        String url = "http://127.0.0.1:" + stub.getAddress().getPort();
        var service = new PostTagSuggestionService(tags, json, loader, url, url + "/unused");
        var draft = json.readValue("{\"boardCode\":\"QUESTION\",\"title\":\"질문\",\"content\":\"서버 개발\"}",
                PostTagSuggestionService.Draft.class);
        try {
            assertThat(service.suggest(7L, new PostTagSuggestionService.Draft(BoardCode.INFO, "", " ", null))).isEmpty();
            verifyNoInteractions(tags);
            assertThat(service.suggest(7L, draft)).containsExactly(new PostTagSuggestionService.Suggestion(53, "백엔드", "개발"));
            assertThat(json.readTree(sent.get()).properties()).hasSize(3);
            verifyNoInteractions(loader);

            when(loader.load(7L, "my-key")).thenReturn(new byte[]{9, 2, 7});
            var imageService = new PostTagSuggestionService(tags, json, loader, url + "/unused", url);
            assertThat(imageService.suggest(7L, new PostTagSuggestionService.Draft(BoardCode.INFO, "", "", "my-key")))
                    .containsExactly(new PostTagSuggestionService.Suggestion(53, "백엔드", "개발"));
            var payload = json.readTree(sent.get());
            assertThat(payload.get("imageBase64").binaryValue()).containsExactly(9, 2, 7);
            assertThat(payload.get("title").asText()).isEmpty();
            assertThat(payload.has("imageKey")).isFalse();
        } finally {
            stub.stop(0);
        }
        assertThatThrownBy(() -> service.suggest(7L, draft)).isInstanceOf(CustomException.class);
        verify(tags, times(2)).findSelectableForPost(anyCollection());
        verifyNoMoreInteractions(tags);
    }
}
