package CamNecT.server.domain.gifticon.scheduler;

import CamNecT.server.domain.gifticon.model.GifticonExportBatch;
import CamNecT.server.domain.gifticon.service.GifticonExportDeliveryService;
import CamNecT.server.domain.gifticon.service.GifticonExportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GifticonPurchaseExportSchedulerTest {

    @Mock GifticonExportService exportService;
    @Mock GifticonExportDeliveryService deliveryService;

    @Test
    void dailyExportDrainsAllChunksThroughInitialHighWaterMark() {
        GifticonExportBatch newBatch = GifticonExportBatch.builder()
                .id(30L)
                .fileName("batch-30.xlsx")
                .itemCount(1)
                .build();
        var next = GifticonExportBatch.builder().id(31L).itemCount(1).build();
        when(exportService.openExportWindow()).thenReturn(501L);
        when(exportService.exportRequestedPurchasesToXlsx(501L)).thenReturn(newBatch, next, null);

        new GifticonPurchaseExportScheduler(exportService, deliveryService).exportPurchases();

        InOrder order = inOrder(deliveryService, exportService);
        order.verify(exportService).exportRequestedPurchasesToXlsx(501L);
        order.verify(deliveryService).deliverBatch(30L);
        order.verify(exportService).exportRequestedPurchasesToXlsx(501L);
        order.verify(deliveryService).deliverBatch(31L);
        order.verify(exportService).exportRequestedPurchasesToXlsx(501L);
    }

    @Test
    void restartStillDeliversReadyBatchWhenThereAreNoNewPurchases() {
        when(deliveryService.findDueReadyBatchIds()).thenReturn(List.of(10L));

        new GifticonPurchaseExportScheduler(exportService, deliveryService).retryDueBatches();

        InOrder order = inOrder(deliveryService, exportService);
        order.verify(exportService).currentExportWindow();
        order.verify(deliveryService).findDueReadyBatchIds();
        order.verify(deliveryService).deliverBatch(10L);
        order.verifyNoMoreInteractions();
    }
}
