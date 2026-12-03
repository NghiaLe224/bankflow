package com.bankflow.payment.repository;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.payment.entity.PaymentEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface PaymentRepository extends JpaRepository<PaymentEntity, Long> {

    @Query("""
             select p from PaymentEntity p
                         where p.status = :status
                                     and (
                                             (
                                               p.nextRetryAt is null
                                               and p.updatedAt <= :cutoff
                                              )
                                               or
                                                (
                                                   p.nextRetryAt is not null
                                                   and p.nextRetryAt <= :now
                                                  )
                                                 )
            order by p.updatedAt asc, p.id asc
            """)
    List<PaymentEntity> findEligibleRecoveryBatch(
            @Param("status") PaymentStatus status,
            @Param("cutoff") OffsetDateTime cutoff,
            @Param("now") Instant now,
            Pageable pageable
    );
}
