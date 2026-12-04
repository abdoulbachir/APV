package org.apvgakasinay.identity.internal;

import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.identity.DatabasePurpose;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;

/**
 * The beans of the operator command, and nothing else. It is started on its own, without a
 * web server and without any controller, filter or session machinery: the command is not
 * reachable over the network because nothing that listens is ever created.
 *
 * Deliberately not a stereotype-annotated class, so the web application's component scan
 * ignores it.
 */
@EnableAutoConfiguration
@Import({IdentityProperties.class, OperatorConfiguration.RequiredConfiguration.class, IdentityClock.class, AccountRepository.class, SessionStore.class, Audit.class, StaffAdministration.class,
        OperatorCommands.class, DatabasePurpose.class,
        // The sweep of the profile picture directory, and the operator's way to let one refused run pass.
        PictureSettings.class, PictureStore.class, PictureRows.class, PictureSweep.class, PictureCommands.class,
        // The email commands (contract/email.md 2.3, 2.4): a test message, and the outbox's state.
        org.apvgakasinay.identity.internal.email.EmailSettings.class, org.apvgakasinay.identity.internal.email.SmtpTransport.class,
        EmailCommands.class,
        // The emails of every staff and payment-method change to the super administrators (contract/super-administration.md 5.1, D10).
        Keys.class, org.apvgakasinay.identity.internal.email.OutboxCipher.class, org.apvgakasinay.identity.internal.email.EmailOutbox.class,
        SuperAdminMailService.class})
@ComponentScan(basePackageClasses = AuditService.class)
public class OperatorConfiguration {

    /**
     * The operator command runs under the same configuration rules as the server. It refuses to
     * run without the keys and without a suitable breached-password list, although it evaluates
     * no password itself: a deployment whose server could not start must not be administered
     * as if it could.
     */
    static class RequiredConfiguration {

        @org.springframework.context.annotation.Bean
        BreachedPasswords breachedPasswords(IdentityProperties properties) {
            return BreachedPasswords.forOperator(properties);
        }
    }
}
