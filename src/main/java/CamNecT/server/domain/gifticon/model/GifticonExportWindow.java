package CamNecT.server.domain.gifticon.model;

import jakarta.persistence.*;

@Entity
@Table(name = "gifticon_export_window")
public class GifticonExportWindow {
    @Id
    private Integer id;
    @Column(name = "through_id", nullable = false)
    private Long throughId;
}
