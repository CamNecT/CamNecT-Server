package CamNecT.server.domain.alumni.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;

import java.util.List;

@Getter
public class AlumniSearchResponse extends SliceImpl<AlumniPreviewResponse> {
    @Schema(description = "이름과 선택한 태그 조건을 모두 만족하는 동문 수")
    private final long totalElements;

    @Schema(description = "이름과 관심 태그로 필터링하기 전, 현재 사용자가 탐색할 수 있는 전체 동문 수")
    private final long totalAlumniCount;

    public AlumniSearchResponse(List<AlumniPreviewResponse> content, Pageable pageable,
                               boolean hasNext, long filteredCount, long totalAlumniCount) {
        super(content, pageable, hasNext);
        this.totalElements = filteredCount;
        this.totalAlumniCount = totalAlumniCount;
    }
}
