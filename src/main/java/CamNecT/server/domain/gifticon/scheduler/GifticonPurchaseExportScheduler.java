package CamNecT.server.domain.gifticon.scheduler;

import CamNecT.server.domain.gifticon.model.GifticonExportBatch;
import CamNecT.server.domain.gifticon.service.GifticonExportDeliveryService;
import CamNecT.server.domain.gifticon.service.GifticonExportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class GifticonPurchaseExportScheduler {

    private final GifticonExportService exportService;
    private final GifticonExportDeliveryService deliveryService;

    @Scheduled(cron = "${app.gifticon.export-cron:0 10 3 * * *}")
    public void exportPurchases() {
        try {
            Long throughId = exportService.openExportWindow();
            if (throughId == null) return;
            GifticonExportBatch batch;
            while ((batch = exportService.exportRequestedPurchasesToXlsx(throughId)) != null) {
                log.info("[GifticonPurchaseExportScheduler] exported: {} ({})",
                        batch.getFileName(), batch.getItemCount());
                deliverSafely(batch.getId());
            }
        } catch (Exception e) {
            log.error("[GifticonPurchaseExportScheduler] export failed", e);
        }
    }

    @Scheduled(cron = "${app.gifticon.export-retry-cron:0 */10 * * * *}")
    public void retryDueBatches() {
        try {
            Long throughId = exportService.currentExportWindow();
            if (throughId != null) {
                exportService.exportRequestedPurchasesToXlsx(throughId);
            }
        } catch (RuntimeException e) {
            log.error("[GifticonPurchaseExportScheduler] resume failed", e);
        }
        deliveryService.reportStaleSubmissions();
        for (Long batchId : deliveryService.findDueReadyBatchIds()) {
            deliverSafely(batchId);
        }
    }

    private void deliverSafely(Long batchId) {
        try {
            GifticonExportDeliveryService.DeliveryOutcome outcome = deliveryService.deliverBatch(batchId);
            log.info("[GifticonPurchaseExportScheduler] delivery batchId={} outcome={}", batchId, outcome);
        } catch (Exception e) {
            log.error("[GifticonPurchaseExportScheduler] delivery failed batchId={}", batchId, e);
        }
    }
}
