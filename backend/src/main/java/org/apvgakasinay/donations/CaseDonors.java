package org.apvgakasinay.donations;

import java.util.List;
import org.apvgakasinay.identity.CaseMail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The donors of a case, as the emails about it need them (contract/case-administration.md
 * 12.4.1): every confirmed gift to the case that is not wholly reversed or refunded, with what
 * still stands of it, linked to an account or carrying a guest's address for gift emails. Which
 * of them may receive an email is the identity module's to decide. Runs in the caller's
 * transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class CaseDonors {

    private final JdbcClient jdbc;

    public CaseDonors(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One entry per standing gift, newest last. Guest entries without an address are left out. */
    public List<CaseMail.Donor> of(long caseId) {
        return jdbc.sql("""
                        select d.id, d.account_id, d.updates_email, d.report_language,
                               d.confirmed_amount_cents - coalesce((select sum(c.amount_cents) from donation_correction c where c.donation_id = d.id), 0)
                                   as standing
                          from donation d
                         where d.state = 'confirmed' and d.confirmed_case_id = :caseId
                           and (d.account_id is not null or d.updates_email is not null)
                         order by d.id
                        """)
                .param("caseId", caseId)
                .query((rs, row) -> new CaseMail.Donor((Long) rs.getObject("account_id"), rs.getString("updates_email"),
                        rs.getString("report_language"), rs.getLong("id"), rs.getLong("standing")))
                .list().stream().filter(donor -> donor.ownCents() > 0).toList();
    }

    /** How many standing confirmed gifts the case has (12.3, "gifts received"). */
    public int count(long caseId) {
        return jdbc.sql("""
                        select count(*) from donation d
                         where d.state = 'confirmed' and d.confirmed_case_id = :caseId
                           and d.confirmed_amount_cents > coalesce((select sum(c.amount_cents) from donation_correction c where c.donation_id = d.id), 0)
                        """)
                .param("caseId", caseId).query(Integer.class).single();
    }
}
