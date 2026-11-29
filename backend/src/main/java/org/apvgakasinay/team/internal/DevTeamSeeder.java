package org.apvgakasinay.team.internal;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.security.SecureRandom;
import javax.imageio.ImageIO;
import org.apvgakasinay.identity.DatabasePurpose;
import org.apvgakasinay.media.PictureEncoding;
import org.apvgakasinay.media.StoredFiles;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Development only: two fictional members, so the About page shows something locally. One has a
 * photo, a drawing generated here and written through the same encoder as an upload; the other
 * has none. Both are published, attested by the development owner account.
 *
 * <p>Nothing here exists outside the dev profile or runs on a database that is not marked
 * disposable, and nothing is created when a member already exists. A real database starts with
 * no member; real people are entered in the browser, with their agreement recorded. No real
 * person's name is in the repository.
 */
@Component
@Profile("dev")
@Order(30)
class DevTeamSeeder implements ApplicationRunner {

    /** The development super administrator (identity's DevAccountSeeder), who attests the seeded publications. */
    private static final String OWNER = "dev.owner@example.test";

    private final TeamRepository members;
    private final TeamPhotoStore store;
    private final DatabasePurpose purpose;
    private final TeamClock clock;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    DevTeamSeeder(TeamRepository members, TeamPhotoStore store, DatabasePurpose purpose, TeamClock clock, JdbcClient jdbc,
                  PlatformTransactionManager transactions) {
        this.members = members;
        this.store = store;
        this.purpose = purpose;
        this.clock = clock;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!purpose.disposable()) {
            System.out.println("DEVELOPMENT TEAM: not created. This database is not marked disposable.");
            return;
        }
        if (transaction.execute(status -> members.count()) > 0) {
            return;
        }
        Optional<Long> owner = jdbc.sql("select id from account where email_normalized = :email").param("email", OWNER)
                .query(Long.class).optional();
        if (owner.isEmpty()) {
            System.out.println("DEVELOPMENT TEAM: not created. The development owner account does not exist.");
            return;
        }
        PictureEncoding.Encoded portrait = portrait();
        String key = store.available() ? StoredFiles.newKey(portrait.format()) : null;
        if (key != null) {
            store.write(key, portrait.bytes());
        }
        Instant now = clock.now();
        transaction.executeWithoutResult(status -> {
            // A disposable database that was emptied by truncating its accounts lost its members and photos
            // but kept the tokens they had, which belong to nothing now: retired, as any token of a photo that is gone.
            jdbc.sql("update team_photo_token set retired_at = :now where retired_at is null")
                    .param("now", java.sql.Timestamp.from(now)).update();
            long amina = members.insert("mem_DevAminaSample00000000", new TeamText("Amina Sample", "Founder", "Fondatrice",
                    "Started the initiative and checks every gift by hand.", "A lancé l’initiative et vérifie chaque don à la main.",
                    "Portrait of Amina Sample", "Portrait d’Amina Sample"), 1, now);
            long idrissa = members.insert("mem_DevIdrissaExample00000", new TeamText("Idrissa Example", "Treasurer", "Trésorier",
                    null, null, null, null), 2, now);
            members.publish(amina, owner.get(), key != null, now);
            members.publish(idrissa, owner.get(), false, now);
            if (key != null) {
                members.storePhoto(amina, new TeamRepository.Photo(key, portrait.format(), portrait.width(), portrait.height(),
                        portrait.bytes().length, sha256(portrait.bytes()), now, null));
                members.makePublic(amina, token(), now);
            }
        });
        System.out.println("DEVELOPMENT TEAM (fictional): Amina Sample" + (key != null ? " with a generated photo" : "") + ", Idrissa Example");
    }

    /** A plain drawing of a person, 640 by 640, written as a PNG and then through the upload's encoder. */
    private static PictureEncoding.Encoded portrait() {
        BufferedImage image = new BufferedImage(640, 640, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2f, 0x6f, 0x6a), 640, 640, new Color(0xe8, 0xb4, 0x4c)));
            g.fillRect(0, 0, 640, 640);
            g.setColor(new Color(0xf6, 0xf1, 0xe7));
            g.fill(new Ellipse2D.Double(220, 130, 200, 200));
            g.fill(new RoundRectangle2D.Double(140, 360, 360, 320, 180, 180));
        } finally {
            g.dispose();
        }
        try {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            return PictureEncoding.reencode(png.toByteArray(), TeamService.PHOTO_SIDE, TeamService.PHOTO_MIN_SIDE);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        } catch (PictureEncoding.Invalid impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String token() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
