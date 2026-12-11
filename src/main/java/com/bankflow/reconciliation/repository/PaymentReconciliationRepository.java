package com.bankflow.reconciliation.repository;

import com.bankflow.payment.domain.PaymentStatus;
import com.bankflow.reconciliation.model.PaymentSnapshot;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

@Repository
public class PaymentReconciliationRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    private static final RowMapper<PaymentSnapshot> ROW_MAPPER =
            (rs, rowNum) -> new PaymentSnapshot(
                    rs.getLong("id"),
                    rs.getString("merchant_reference"),
                    rs.getString("provider_reference"),
                    PaymentStatus.valueOf(
                            rs.getString("status")
                    ),
                    rs.getObject(
                            "updated_at",
                            OffsetDateTime.class
                    )
            );

    public PaymentReconciliationRepository(
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        this.jdbcTemplate = Objects.requireNonNull(
                jdbcTemplate
        );
    }

    public long findHighWaterMark() {

        String sql = """
                SELECT COALESCE(MAX(id), 0)
                FROM payments
                """;

        Long highWaterMark = jdbcTemplate.queryForObject(
                sql,
                new MapSqlParameterSource(),
                Long.class
        );

        return Objects.requireNonNull(highWaterMark);
    }

    public List<PaymentSnapshot> findBatch(
            long lastId,
            long highWaterMark,
            OffsetDateTime cutoff,
            int batchSize
    ) {

        if (lastId < 0) {
            throw new IllegalArgumentException(
                    "Last ID must not be negative"
            );
        }

        if (highWaterMark < 0) {
            throw new IllegalArgumentException(
                    "High-water mark must not be negative"
            );
        }

        Objects.requireNonNull(
                cutoff,
                "Cutoff must not be null"
        );

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive"
            );
        }

        if (lastId >= highWaterMark) {
            return List.of();
        }

        String sql = """
                SELECT
                    id,
                    merchant_reference,
                    provider_reference,
                    status,
                    updated_at
                FROM payments
                WHERE status IN ('SUCCESS', 'FAILED')
                  AND updated_at <= :cutoff
                  AND id > :lastId
                  AND id <= :highWaterMark
                ORDER BY id ASC
                LIMIT :batchSize
                """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("lastId", lastId)
                        .addValue(
                                "highWaterMark",
                                highWaterMark
                        )
                        .addValue("cutoff", cutoff)
                        .addValue("batchSize", batchSize);

        return jdbcTemplate.query(
                sql,
                params,
                ROW_MAPPER
        );
    }
}