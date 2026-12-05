package CamNecT.server.domain.portfolio.dto.response;

import CamNecT.server.domain.portfolio.model.PortfolioProject;

import java.time.LocalDate;

public record PortfolioPreviewResponse(
        Long portfolioId,
        String title,
        String subtitle,
        String thumbnailUrl,
        boolean isPublic,
        boolean isFavorite,
        LocalDate updatedAt
) {
    public PortfolioPreviewResponse withThumbnailUrl(String resolved) {
        return new PortfolioPreviewResponse(portfolioId, title, subtitle, resolved, isPublic, isFavorite, updatedAt);
    }

    public static PortfolioPreviewResponse of(PortfolioProject project, String thumbnailUrl) {
        return new PortfolioPreviewResponse(
                project.getPortfolioId(),
                project.getTitle(),
                project.getSubtitle(),
                thumbnailUrl,
                project.isPublic(),
                project.isFavorite(),
                project.getUpdatedAt()
        );
    }
}
