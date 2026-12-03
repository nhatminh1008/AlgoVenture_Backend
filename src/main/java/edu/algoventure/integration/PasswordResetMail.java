package edu.algoventure.integration;

import edu.algoventure.config.PasswordResetProperties;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

@Component
public class PasswordResetMail {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetMail.class);

    private final JavaMailSender sender;
    private final PasswordResetProperties properties;
    private final TaskExecutor executor;
    private final URI registrationUrl;

    public PasswordResetMail(
            ObjectProvider<JavaMailSender> sender,
            PasswordResetProperties properties,
            @Qualifier("passwordResetMailExecutor") TaskExecutor executor,
            @Value("${spring.mail.host:}") String host,
            @Value("${app.auth.registration.verification-url:}") String registrationUrl) {
        this.properties = properties;
        this.registrationUrl = registrationUrl.isBlank() ? null : URI.create(registrationUrl.strip());
        if (this.registrationUrl != null) validatePublicUrl(this.registrationUrl, "REGISTRATION_VERIFICATION_URL");
        this.executor = executor;
        this.sender = StringUtils.hasText(host) ? sender.getObject() : null;
        if (this.sender != null) {
            if (!StringUtils.hasText(properties.from())) {
                throw new IllegalArgumentException("MAIL_FROM is required when SMTP is enabled.");
            }
            validatePublicUrl(properties.publicUrl(), "PUBLIC_WEB_URL");
            try {
                new InternetAddress(properties.from(), true).validate();
            } catch (AddressException e) {
                throw new IllegalArgumentException("A valid MAIL_FROM is required when SMTP is enabled.");
            }
        }
    }

    public boolean enabled() {
        return sender != null;
    }

    @TransactionalEventListener
    public void afterCommit(Delivery event) {
        try {
            executor.execute(() -> send(event));
        } catch (TaskRejectedException e) {
            log.warn("Password reset mail queue is full.");
        }
    }

    public boolean registrationEnabled() {
        return enabled() && registrationUrl != null;
    }

    @TransactionalEventListener
    public void afterRegistrationCommit(RegistrationDelivery event) {
        try {
            executor.execute(() -> {
                var message = new SimpleMailMessage();
                message.setFrom(properties.from());
                message.setTo(event.email());
                message.setSubject("AlgoVenture - Xác thực email");
                String link = registrationUrl.toASCIIString()
                        + "#registrationId=" + event.registrationId() + "&token=" + event.token();
                message.setText("""
                        Mã xác thực AlgoVenture của bạn là %s.

                        Bạn cũng có thể mở liên kết sau để hoàn tất đăng ký:
                        %s

                        Mã và liên kết hết hạn sau %d phút.
                        Nếu bạn không yêu cầu đăng ký, hãy bỏ qua email này.
                        """.formatted(event.otp(), link, event.ttlMinutes()));
                try {
                    sender.send(message);
                } catch (MailException e) {
                    log.warn("Registration verification email could not be delivered.");
                }
            });
        } catch (TaskRejectedException e) {
            log.warn("Registration verification mail queue is full.");
        }
    }

    @TransactionalEventListener
    public void afterOtpCommit(OtpDelivery event) {
        try {
            executor.execute(() -> {
                var message = new SimpleMailMessage();
                message.setFrom(properties.from());
                message.setTo(event.email());
                message.setSubject("AlgoVenture - Mã " + event.action());
                message.setText("""
                        Mã %s AlgoVenture của bạn là %s.

                        Mã có hiệu lực trong %d phút và chỉ sử dụng được một lần.
                        Nếu bạn không yêu cầu %s, hãy bỏ qua email này.
                        """.formatted(event.action(), event.otp(), event.ttlMinutes(), event.action()));
                try {
                    sender.send(message);
                } catch (MailException e) {
                    log.warn("Account OTP email could not be delivered.");
                }
            });
        } catch (TaskRejectedException e) {
            log.warn("Account OTP mail queue is full.");
        }
    }

    @TransactionalEventListener
    public void afterDeactivationCommit(DeactivationDelivery event) {
        if (!enabled()) return;
        try {
            executor.execute(() -> {
                var message = new SimpleMailMessage();
                message.setFrom(properties.from());
                message.setTo(event.email());
                message.setSubject("AlgoVenture - Tài khoản đã bị vô hiệu hóa");
                String time = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss XXX")
                        .format(event.at().atZoneSameInstant(ZoneId.of("Asia/Ho_Chi_Minh")));
                message.setText("Tài khoản AlgoVenture của bạn đã bị vô hiệu hóa vào " + time
                        + ".\n\nBạn không thể đăng nhập trong thời gian này. Dữ liệu, điểm, tiến độ và thành tựu đã lưu vẫn được giữ nguyên."
                        + "\nVui lòng liên hệ giảng viên hoặc quản trị viên để được hỗ trợ.");
                try { sender.send(message); }
                catch (MailException exception) { log.warn("Account deactivation email could not be delivered."); }
            });
        } catch (TaskRejectedException exception) { log.warn("Account deactivation mail queue is full."); }
    }

    public record DeactivationDelivery(String email, OffsetDateTime at) {
        @Override public String toString() { return "Account deactivation delivery"; }
    }

    private void send(Delivery event) {
        String base = properties.publicUrl().toASCIIString();
        String link = base + (base.endsWith("/") ? "" : "/") + "#reset-token=" + event.token();
        var message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(event.email());
        message.setSubject("AlgoVenture - Đặt lại mật khẩu");
        message.setText("""
                Mở liên kết sau để đặt lại mật khẩu AlgoVenture:
                %s

                Liên kết có hiệu lực trong %d phút và chỉ sử dụng được một lần.
                Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.
                """.formatted(link, properties.ttl().toMinutes()));
        try {
            sender.send(message);
        } catch (MailException e) {
            // The mail exception can contain the destination or message body.
            log.warn("Password reset email could not be delivered.");
        }
    }

    private static void validatePublicUrl(URI url, String property) {
        if (url != null && url.getHost() != null && url.getUserInfo() == null
                && url.getRawQuery() == null && url.getRawFragment() == null
                && ("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(url.getHost().toLowerCase(Locale.ROOT)))) {
            return;
        }
        throw new IllegalArgumentException(property + " must be an HTTPS URL or a local HTTP URL without a query or fragment.");
    }

    public record RegistrationDelivery(String email, UUID registrationId, String otp, String token, long ttlMinutes) {
        @Override
        public String toString() {
            return "Registration verification delivery";
        }
    }

    public record OtpDelivery(String email, String otp, long ttlMinutes, String action) {
        public OtpDelivery(String email, String otp, long ttlMinutes) {
            this(email, otp, ttlMinutes, "đặt lại mật khẩu");
        }

        @Override
        public String toString() {
            return "Account OTP delivery";
        }
    }

    public record Delivery(String email, String token) {
        @Override
        public String toString() {
            return "Password reset delivery";
        }
    }
}
