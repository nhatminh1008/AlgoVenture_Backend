package edu.algoventure.account;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AccountMailWorker {
    private static final Logger log = LoggerFactory.getLogger(AccountMailWorker.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final JdbcTemplate jdbc;
    private final JavaMailSender sender;
    private final String from;
    private final TaskExecutor executor;
    private final AccountMetrics metrics;
    private final AtomicBoolean running = new AtomicBoolean();

    public AccountMailWorker(JdbcTemplate jdbc, AccountMetrics metrics, ObjectProvider<JavaMailSender> senders,
                             @Qualifier("passwordResetMailExecutor") TaskExecutor executor,
                             @Value("${spring.mail.host:}") String host,
                             @Value("${app.auth.password-reset.from:}") String from) {
        this.jdbc = jdbc;
        this.metrics = metrics;
        this.executor = executor;
        this.from = from;
        this.sender = host.isBlank() ? null : senders.getObject();
    }

    @Scheduled(fixedDelayString = "${app.account.mail-delay:2000}", initialDelayString = "${app.account.mail-delay:2000}")
    public void poll() {
        if (sender == null || !running.compareAndSet(false, true)) return;
        try {
            executor.execute(() -> {
                try {
                    for (int i = 0; i < 10 && deliverOne(); i++) { /* bounded batch */ }
                } catch (RuntimeException failure) {
                    metrics.workerFailures.increment();
                    throw failure;
                } finally {
                    running.set(false);
                }
            });
        } catch (RuntimeException rejected) {
            metrics.workerFailures.increment();
            running.set(false);
            throw rejected;
        }
    }

    // Claim only when the worker is running. No JDBC transaction spans the SMTP call.
    boolean deliverOne() {
        if (sender == null) return false;
        UUID lease = UUID.randomUUID();
        var jobs = jdbc.query("""
                WITH candidate AS (
                    SELECT e.event_id FROM account_outbox e WHERE e.mail_due <= now()
                    AND NOT EXISTS (SELECT 1 FROM account_outbox earlier
                        WHERE earlier.account_id=e.account_id AND earlier.auth_version<e.auth_version
                          AND earlier.mail_due IS NOT NULL)
                    ORDER BY e.mail_due,e.event_id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE account_outbox o SET mail_status='sending', mail_attempts=mail_attempts+1,
                    mail_due=now()+interval '2 minutes', mail_lease=?
                FROM candidate c, app_users u WHERE o.event_id=c.event_id AND u.id=o.account_id
                RETURNING o.event_id,o.event_type,o.occurred_at,o.recipient=u.email AS same_address,u.email
                """, (rs, n) -> new Job(rs.getObject(1, UUID.class), AccountOutbox.Change.valueOf(rs.getString(2)),
                rs.getObject(3, OffsetDateTime.class), rs.getBoolean(4), rs.getString(5)), lease);
        if (jobs.isEmpty()) return false;
        var job = jobs.getFirst();
        if (!job.sameAddress()) {
            finish(job, lease, "superseded");
            return true;
        }
        try {
            sender.send(message(job));
        } catch (RuntimeException failure) {
            metrics.smtpFailures.increment();
            jdbc.update("""
                    UPDATE account_outbox SET mail_lease=NULL,
                        mail_status=CASE WHEN mail_attempts>=8 THEN 'failed' ELSE 'pending' END,
                        mail_due=CASE WHEN mail_attempts<8 THEN now()+make_interval(secs=>least(3600,5*power(2,mail_attempts))) END
                    WHERE event_id=? AND mail_lease=?
                    """, job.id(), lease);
            log.warn("Account mail failed for event {} ({})", job.id(), failure.getClass().getSimpleName());
            return true;
        }
        finish(job, lease, "sent");
        return true;
    }

    private void finish(Job job, UUID lease, String status) {
        jdbc.update("""
                UPDATE account_outbox SET mail_status=?, mail_due=NULL, mail_lease=NULL, recipient=NULL
                WHERE event_id=? AND mail_lease=?
                """, status, job.id(), lease);
    }

    private SimpleMailMessage message(Job job) {
        var mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(job.email());
        boolean active = job.change() == AccountOutbox.Change.AccountReactivated;
        String state = active ? "được kích hoạt lại" : "bị vô hiệu hóa";
        mail.setSubject("AlgoVenture - Tài khoản đã " + state);
        mail.setText("Tài khoản AlgoVenture của bạn đã " + state + " vào " + TIME.format(job.at())
                + " (giờ Việt Nam).\n\n"
                + (active ? "Bạn có thể đăng nhập lại bằng thông tin hiện tại. Phiên cũ đã hết hiệu lực."
                          : "Bạn không thể đăng nhập trong thời gian này.")
                + " Dữ liệu, điểm, tiến độ và thành tựu đã lưu vẫn được giữ nguyên."
                + "\nVui lòng liên hệ giảng viên hoặc quản trị viên nếu cần hỗ trợ.");
        return mail;
    }

    private record Job(UUID id, AccountOutbox.Change change, OffsetDateTime at, boolean sameAddress, String email) {
        @Override public String toString() { return change + " " + id; }
    }
}
