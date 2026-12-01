package org.apvgakasinay.donations.internal;

import org.apvgakasinay.identity.GiftNames;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The public identifier of a gift, for the identity module's email audit records (R3 of the email re-check). */
@Component
class DonationGiftNames implements GiftNames {

    private final JdbcClient jdbc;

    DonationGiftNames(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String publicId(long giftId) {
        return jdbc.sql("select public_id from donation where id = :id").param("id", giftId).query(String.class).optional().orElse(null);
    }
}
