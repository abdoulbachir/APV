package org.apvgakasinay.donations;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queues again the gift emails that were waiting when their case was withdrawn from view
 * (contract/case-administration.md 6.6, 6; 12.9, 3b): for each gift, the latest event that was
 * emailed about is recorded again, due at once, so the email is written again with the case's
 * stored title, now the neutral notice. It is then an ordinary gift email: it waits on the
 * per-address gift limit like any other. Runs in the caller's transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class GiftEmailsAgain {

    private final JdbcClient jdbc;

    public GiftEmailsAgain(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void again(Collection<Long> giftIds, Instant now) {
        for (Long giftId : giftIds) {
            jdbc.sql("""
                            insert into gift_email_event (donation_id, kind, correction_id, created_at, due_at)
                            select donation_id, kind, correction_id, :now, :now
                              from gift_email_event
                             where donation_id = :gift and outcome = 'queued'
                             order by created_at desc, id desc
                             limit 1
                            """)
                    .param("gift", giftId).param("now", Timestamp.from(now)).update();
        }
    }
}
