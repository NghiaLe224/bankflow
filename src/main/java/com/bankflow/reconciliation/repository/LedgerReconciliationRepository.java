package com.bankflow.reconciliation.repository;

import com.bankflow.reconciliation.model.LedgerSnapshot;
import com.bankflow.transfer.enums.TransferStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Objects;

@Repository
public class LedgerReconciliationRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    private static final RowMapper<LedgerSnapshot> ROW_MAPPER =
            (rs, rowNum) -> new LedgerSnapshot(
                    rs.getLong("transfer_id"),
                    TransferStatus.valueOf(
                            rs.getString("status")
                    ),
                    rs.getBigDecimal("transfer_amount"),
                    rs.getLong("entry_count"),
                    rs.getLong("debit_count"),
                    rs.getLong("credit_count"),
                    rs.getBigDecimal("debit_total"),
                    rs.getBigDecimal("credit_total"),
                    rs.getLong("amount_mismatch_count"),
                    rs.getLong("currency_mismatch_count"),
                    rs.getLong("account_mismatch_count")
            );

    public LedgerReconciliationRepository(
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        this.jdbcTemplate = Objects.requireNonNull(
                jdbcTemplate
        );
    }

    public long findHighWaterMark() {

        String sql = """
                SELECT COALESCE(MAX(id), 0)
                FROM transfers
                """;

        Long highWaterMark = jdbcTemplate.queryForObject(
                sql,
                new MapSqlParameterSource(),
                Long.class
        );

        return Objects.requireNonNull(highWaterMark);
    }

    public List<LedgerSnapshot> findBatch(
            long lastId,
            long highWaterMark,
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

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive"
            );
        }

        if (lastId >= highWaterMark) {
            return List.of();
        }

        String sql = """
                WITH transfer_batch AS (
                    SELECT
                        id,
                        from_account_id,
                        to_account_id,
                        amount,
                        currency,
                        status
                    FROM transfers
                    WHERE id > :lastId
                      AND id <= :highWaterMark
                    ORDER BY id ASC
                    LIMIT :batchSize
                )
                SELECT
                    t.id AS transfer_id,
                    t.status,
                    t.amount AS transfer_amount,

                    COUNT(l.id) AS entry_count,

                    COUNT(l.id) FILTER (
                        WHERE l.entry_type = 'DEBIT'
                    ) AS debit_count,

                    COUNT(l.id) FILTER (
                        WHERE l.entry_type = 'CREDIT'
                    ) AS credit_count,

                    COALESCE(
                        SUM(l.amount) FILTER (
                            WHERE l.entry_type = 'DEBIT'
                        ),
                        0
                    ) AS debit_total,

                    COALESCE(
                        SUM(l.amount) FILTER (
                            WHERE l.entry_type = 'CREDIT'
                        ),
                        0
                    ) AS credit_total,

                    COUNT(l.id) FILTER (
                        WHERE l.amount <> t.amount
                    ) AS amount_mismatch_count,

                    COUNT(l.id) FILTER (
                        WHERE l.currency <> t.currency
                    ) AS currency_mismatch_count,

                    COUNT(l.id) FILTER (
                        WHERE
                            (
                                l.entry_type = 'DEBIT'
                                AND l.account_id <> t.from_account_id
                            )
                            OR
                            (
                                l.entry_type = 'CREDIT'
                                AND l.account_id <> t.to_account_id
                            )
                    ) AS account_mismatch_count

                FROM transfer_batch t

                LEFT JOIN ledger_entries l
                    ON l.transfer_id = t.id

                GROUP BY
                    t.id,
                    t.status,
                    t.amount

                ORDER BY t.id ASC
                """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("lastId", lastId)
                        .addValue(
                                "highWaterMark",
                                highWaterMark
                        )
                        .addValue("batchSize", batchSize);

        return jdbcTemplate.query(
                sql,
                params,
                ROW_MAPPER
        );
    }
}
