package CamNecT.server.domain.alumni.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;

@Getter
public class AlumniSearchResponse extends PageImpl<AlumniPreviewResponse> {
    @Schema(description = "이름과 관심 태그로 필터링하기 전, 현재 사용자가 탐색할 수 있는 전체 동문 수")
    private final long totalAlumniCount;

    public AlumniSearchResponse(List<AlumniPreviewResponse> content, Pageable pageable,
                               long filteredCount, long totalAlumniCount) {
        super(content, pageable, filteredCount);
        this.totalAlumniCount = totalAlumniCount;
    }
}
