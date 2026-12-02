package org.apvgakasinay.caseadmin.internal;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Consent;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.springframework.stereotype.Component;

/**
 * Whether each picture of a case is public, decided again after every change of the case
 * (contract/case-administration.md 7.3, 8): a picture is public while the case is published and not
 * withdrawn, the consent in force has {@code pictures}, the picture is attached (the cover, a
 * gallery place, the picture of an update not removed) and both its descriptions are set. A
 * picture that becomes public gets a new token; one that stops being public has its token retired,
 * never to be issued again (M&P 4). Runs in the caller's transaction, under the case's lock.
 */
@Component
class CasePublicity {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final CaseAdminRepository cases;
    private final CasePictureRepository pictures;

    CasePublicity(CaseAdminRepository cases, CasePictureRepository pictures) {
        this.cases = cases;
        this.pictures = pictures;
    }

    /** Brings every picture of the case to what the rules say now. */
    void refresh(long caseId, Instant now) {
        StaffCase aidCase = cases.byId(caseId).orElseThrow();
        boolean picturesShown = picturesShown(aidCase);
        for (Picture picture : pictures.ofCase(caseId)) {
            boolean shouldBe = picturesShown && attached(aidCase, picture) && picture.described();
            if (shouldBe && picture.token() == null) {
                pictures.makePublic(picture.mediaId(), newToken(), now);
            } else if (!shouldBe && picture.token() != null) {
                pictures.retire(picture.mediaId(), picture.token(), now);
            }
        }
        // Pictures imported before 0.9.0 follow the case's consent and withdrawal by their flag alone.
        pictures.setImportedPicturesPublished(caseId, picturesShown);
    }

    /** Whether the case shows pictures at all now. */
    boolean picturesShown(StaffCase aidCase) {
        if (!aidCase.published() || aidCase.withdrawn()) {
            return false;
        }
        Consent consent = cases.consent(aidCase.id()).orElse(null);
        return consent != null && consent.pictures();
    }

    private static boolean attached(StaffCase aidCase, Picture picture) {
        return switch (picture.kind()) {
            case "cover" -> aidCase.coverMediaId() != null && aidCase.coverMediaId() == picture.mediaId();
            case "gallery" -> picture.position() != null;
            case "update" -> picture.updateId() != null && !picture.updateRemoved();
            default -> false;
        };
    }

    /** A new public token: 128 random bits, never one that was issued before. */
    private String newToken() {
        while (true) {
            byte[] bytes = new byte[16];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (!pictures.tokenEverIssued(token)) {
                return token;
            }
        }
    }
}
