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

    @Query("""
            select p from GifticonProduct p where p.isActive = true
            order by case when p.pricePoints <= 10000 then 0
                          when p.pricePoints < 20000 then 1 else 2 end,
                     p.sortScore desc, p.id desc
            """)
    List<GifticonProduct> findActiveInPopularOrder();

    List<GifticonProduct> findAllByIsActiveTrueOrderByPricePointsAscIdDesc();

    List<GifticonProduct> findAllByIsActiveTrueOrderByPricePointsDescIdDesc();
}
