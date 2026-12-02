package CamNecT.server.domain.gifticon.repository;


import CamNecT.server.domain.gifticon.model.GifticonProduct;
import org.springframework.data.jpa.repository.JpaRepository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface GifticonProductRepository extends JpaRepository<GifticonProduct, Long> {

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select p from GifticonProduct p where p.id = :id")
    Optional<GifticonProduct> findForPurchase(@Param("id") Long id);

    List<GifticonProduct> findAllByIsActiveTrueOrderBySortScoreDescIdDesc();

    List<GifticonProduct> findAllByIsActiveTrueOrderByPricePointsAscIdDesc();

    List<GifticonProduct> findAllByIsActiveTrueOrderByPricePointsDescIdDesc();
}
