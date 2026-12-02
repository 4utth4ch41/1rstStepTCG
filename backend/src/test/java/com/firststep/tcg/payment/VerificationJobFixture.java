package com.firststep.tcg.payment;

import com.firststep.tcg.payment.verification.JdbcVerificationJobs;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/** Standalone synthetic H2 fixture. Does NOT execute V8/V9 or use Flyway. */
final class VerificationJobFixture {
    final DriverManagerDataSource datasource;
    final DataSourceTransactionManager manager;
    final TransactionTemplate transactions;
    final JdbcTemplate jdbc;
    final JdbcVerificationJobs jobs;
    VerificationJobFixture() throws Exception {
        datasource = new DriverManagerDataSource("jdbc:h2:mem:verification-jobs-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
        try (var c = datasource.getConnection()) {
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:verification-jobs-");
        }
        jdbc = new JdbcTemplate(datasource);
        jdbc.execute("CREATE TABLE payments(id bigint PRIMARY KEY)");
        jdbc.execute("""
            CREATE TABLE payment_verification_jobs(
             payment_id bigint PRIMARY KEY REFERENCES payments(id),request_key varchar(100) NOT NULL UNIQUE,
             state varchar(32) NOT NULL,created_at timestamp(6) with time zone NOT NULL,
             started_at timestamp(6) with time zone,finished_at timestamp(6) with time zone,result_code varchar(64),
             CHECK(state IN ('QUEUED','IN_PROGRESS','VERIFIED','REJECTED','UNKNOWN','STALE')),
             CHECK((state='QUEUED' AND started_at IS NULL AND finished_at IS NULL AND result_code IS NULL) OR
              (state='IN_PROGRESS' AND started_at IS NOT NULL AND started_at>=created_at AND finished_at IS NULL AND result_code IS NULL) OR
              (state IN ('VERIFIED','REJECTED','UNKNOWN','STALE') AND started_at IS NOT NULL AND started_at>=created_at
               AND finished_at IS NOT NULL AND finished_at>=started_at AND result_code IS NOT NULL AND LENGTH(TRIM(result_code))>0)))
            """);
        jdbc.update("INSERT INTO payments VALUES(1),(2)");
        manager = new DataSourceTransactionManager(datasource);
        transactions = new TransactionTemplate(manager);
        jobs = new JdbcVerificationJobs(jdbc);
    }
    <T> T write(Supplier<T> work) { return transactions.execute(status -> work.get()); }
    void change(Runnable work) { transactions.executeWithoutResult(status -> work.run()); }
}
