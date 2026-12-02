package org.apvgakasinay.identity.internal;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import org.apvgakasinay.identity.CaseMail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The identity module's side of the emails about cases (contract/case-administration.md 12): what
 * case administration may do to the outbox. Rendering and queueing are added with the case emails.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class CaseMailService implements CaseMail {

    private final JdbcClient jdbc;
    private final IdentityClock clock;

    CaseMailService(JdbcClient jdbc, IdentityClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public int abandonCaseEmails(long caseId, String reason) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = :reason, recipient_sealed = null, message_sealed = null,
                                                sending_until = null
                         where case_id = :caseId and sent_at is null and abandoned_at is null
                        """)
                .param("now", Timestamp.from(clock.now())).param("reason", reason).param("caseId", caseId).update();
    }

    @Override
    public List<Long> abandonGiftEmails(long caseId) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'case_withdrawn', recipient_sealed = null,
                                                message_sealed = null, sending_until = null
                         where case_id = :caseId and category = 'gift' and sent_at is null and abandoned_at is null
                        returning gift_id
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", caseId).query(Long.class).list().stream().distinct().toList();
    }

    @Override
    public int abandonEmailsWithPictures(long caseId, Collection<Long> pictureMediaIds) {
        return jdbc.sql("""
                        update email_outbox set abandoned_at = :now, abandon_reason = 'picture_not_covered', recipient_sealed = null,
                                                message_sealed = null, sending_until = null
                         where case_id = :caseId and picture_media_id in (:media) and sent_at is null and abandoned_at is null
                        """)
                .param("now", Timestamp.from(clock.now())).param("caseId", caseId).param("media", pictureMediaIds).update();
    }
}
