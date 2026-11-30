package CamNecT.server.domain.community.service;

import CamNecT.server.domain.community.model.enums.BoardCode;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.bydomains.CommunityErrorCode;
import CamNecT.server.global.common.response.errorcode.bydomains.StorageErrorCode;
import CamNecT.server.global.tag.dto.TagDto;
import CamNecT.server.global.tag.repository.TagRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

import static CamNecT.server.domain.community.dto.request.CommunityRequestLimits.*;

@Service
public class PostTagSuggestionService {
    public record Draft(@NotNull BoardCode boardCode, @NotNull @Size(max = MAX_TITLE_LENGTH) String title,
                        @NotNull @Size(max = MAX_POST_CONTENT_LENGTH) String content,
                        @Schema(nullable = true, description = "선택 사항. 본인이 커뮤니티 첨부로 업로드한 임시 이미지의 fileKey. JPEG, PNG, WebP 한 장, 최대 8,000,000바이트")
                        @Size(min = 1, max = MAX_FILE_KEY_LENGTH) String imageKey) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ReaderInput(BoardCode boardCode, String title, String content, byte[] imageBase64) {}
    public record Suggestion(long id, String name, String evidence) {}
    record Candidate(long id, String evidence) {}

    private final TagRepository tags;
    private final ObjectMapper json;
    private final RestClient reader;
    private final RestClient imageReader;
    private final DraftTagImageLoader images;
    private final Semaphore capacity = new Semaphore(2);
    private final Semaphore imageCapacity = new Semaphore(1);

    public PostTagSuggestionService(TagRepository tags, ObjectMapper json, DraftTagImageLoader images,
                                    @Value("${community.tag-reader-url:http://tag-reader:8081}") String url,
                                    @Value("${community.tag-image-reader-url:http://tag-image-reader:8081}") String imageUrl) {
        this.tags = tags;
        this.json = json;
        this.images = images;
        this.reader = client(url, 4000);
        this.imageReader = client(imageUrl, 45000);
    }

    private static RestClient client(String url, int timeoutMillis) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(800);
        factory.setReadTimeout(timeoutMillis);
        return RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public List<Suggestion> suggest(Long userId, Draft draft) {
        boolean hasImage = draft.imageKey() != null;
        if (!hasImage && draft.title().isBlank() && draft.content().isBlank()) return List.of();
        Semaphore permits = hasImage ? imageCapacity : capacity;
        if (!permits.tryAcquire()) throw new CustomException(CommunityErrorCode.TAG_SUGGESTIONS_UNAVAILABLE);
        List<Candidate> candidates;
        try {
            byte[] image = hasImage ? images.load(userId, draft.imageKey()) : null;
            byte[] body = json.writeValueAsBytes(new ReaderInput(draft.boardCode(), draft.title(), draft.content(), image));
            RestClient target = hasImage ? imageReader : reader;
            candidates = target.post().uri("/suggest").contentType(MediaType.APPLICATION_JSON)
                    .contentLength(body.length).body(body).retrieve()
                    .body(new ParameterizedTypeReference<List<Candidate>>() {});
        } catch (HttpClientErrorException.UnsupportedMediaType ex) {
            throw new CustomException(hasImage ? StorageErrorCode.UNSUPPORTED_CONTENT_TYPE
                    : CommunityErrorCode.TAG_SUGGESTIONS_UNAVAILABLE);
        } catch (RestClientException | JsonProcessingException ex) {
            throw new CustomException(CommunityErrorCode.TAG_SUGGESTIONS_UNAVAILABLE);
        } finally {
            permits.release();
        }
        if (candidates == null || candidates.isEmpty()) return List.of();
        var ranked = new LinkedHashMap<Long, Candidate>();
        candidates.forEach(candidate -> ranked.putIfAbsent(candidate.id(), candidate));
        var names = tags.findSelectableForPost(ranked.keySet()).stream()
                .collect(Collectors.toMap(TagDto::id, TagDto::name));
        return ranked.values().stream().filter(c -> names.containsKey(c.id())).limit(MAX_TAGS_PER_POST)
                .map(c -> new Suggestion(c.id(), names.get(c.id()), c.evidence())).toList();
    }
}
