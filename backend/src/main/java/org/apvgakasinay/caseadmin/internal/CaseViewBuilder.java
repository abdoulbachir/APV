package org.apvgakasinay.caseadmin.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Comment;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.Consent;
import org.apvgakasinay.caseadmin.internal.CaseAdminRepository.StaffCase;
import org.apvgakasinay.caseadmin.internal.CasePictureRepository.Picture;
import org.apvgakasinay.caseadmin.internal.CaseUpdateRepository.Update;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.media.MediaPath;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.stereotype.Component;

/** Builds the staff answers from the rows, in the caller's transaction (contract/openapi.yaml, Case administration). */
@Component
class CaseViewBuilder {

    private final CaseAdminRepository cases;
    private final CasePictureRepository pictures;
    private final CaseUpdateRepository updates;
    private final StaffAccess staff;

    /** Whether a case accepts gifts is shown as the public reads show it, by their clock (CA 6.2). */
    private final org.apvgakasinay.shared.AppClock readClock;

    CaseViewBuilder(CaseAdminRepository cases, CasePictureRepository pictures, CaseUpdateRepository updates, StaffAccess staff,
                    org.apvgakasinay.shared.AppClock readClock) {
        this.readClock = readClock;
        this.cases = cases;
        this.pictures = pictures;
        this.updates = updates;
        this.staff = staff;
    }

    CaseViews.Detail detail(long caseId, Instant now) {
        StaffCase c = cases.byId(caseId).orElseThrow();
        List<Picture> stored = pictures.ofCase(caseId);
        List<Consent> consents = cases.consents(caseId);
        List<Comment> comments = cases.comments(caseId);
        Set<Long> ids = new HashSet<>();
        if (c.authorAccountId() != null) {
            ids.add(c.authorAccountId());
        }
        consents.forEach(consent -> {
            if (consent.attestedBy() != null) {
                ids.add(consent.attestedBy());
            }
        });
        comments.forEach(comment -> ids.add(comment.reviewer()));
        Map<Long, StaffAccess.Actor> actors = staff.actors(ids);

        CaseViews.Picture cover = stored.stream().filter(p -> p.kind().equals("cover") && c.coverMediaId() != null && c.coverMediaId() == p.mediaId())
                .findFirst().map(CaseViewBuilder::picture).orElse(null);
        List<CaseViews.Picture> gallery = stored.stream().filter(p -> p.kind().equals("gallery") && p.position() != null)
                .sorted((a, b) -> Integer.compare(a.position(), b.position())).map(CaseViewBuilder::picture).toList();
        return new CaseViews.Detail(c.code(), c.status(), actor(actors.get(c.authorAccountId())), c.categoryId(),
                new CaseViews.Text(c.titleEn(), c.titleFr()), new CaseViews.Text(c.summaryEn(), c.summaryFr()),
                new CaseViews.Text(c.storyEn(), c.storyFr()), c.publicName(), c.goalCents(),
                c.deadlineDate() == null ? null : c.deadlineDate().toString(), c.deadlineTimezone(), !c.acceptsDonations(), c.accepting(readClock.now()),
                Timestamps.format(c.collectionEndedAt()), c.collectionGoalReached(), Timestamps.format(c.withdrawnAt()), c.reviewFlag(),
                c.featuredRank(), Timestamps.format(c.publishedAt()), cover, gallery,
                consents.isEmpty() ? null : consent(consents.get(0), actors),
                comments.stream().map(comment -> new CaseViews.ReviewComment(comment.comment(), actor(actors.get(comment.reviewer())),
                        Timestamps.format(comment.createdAt()))).toList(),
                c.received(), Math.max(0, c.delivered()), Timestamps.format(c.createdAt()), Timestamps.format(c.updatedAt()));
    }

    CaseViews.Summary summary(StaffCase c, Map<Long, StaffAccess.Actor> actors, Instant now) {
        return new CaseViews.Summary(c.code(), c.status(), actor(actors.get(c.authorAccountId())), new CaseViews.Text(c.titleEn(), c.titleFr()),
                c.categoryId(), c.accepting(readClock.now()), !c.acceptsDonations(), c.received(), c.goalCents(), c.reviewFlag(), c.featuredRank(), c.withdrawn(),
                Timestamps.format(c.updatedAt()));
    }

    Map<Long, StaffAccess.Actor> authors(List<StaffCase> list) {
        Set<Long> ids = new HashSet<>();
        list.forEach(c -> {
            if (c.authorAccountId() != null) {
                ids.add(c.authorAccountId());
            }
        });
        return staff.actors(ids);
    }

    CaseViews.ConsentHistory consentHistory(long caseId) {
        List<Consent> consents = cases.consents(caseId);
        Set<Long> ids = new HashSet<>();
        consents.forEach(consent -> {
            if (consent.attestedBy() != null) {
                ids.add(consent.attestedBy());
            }
        });
        Map<Long, StaffAccess.Actor> actors = staff.actors(ids);
        return new CaseViews.ConsentHistory(consents.stream().map(consent -> consent(consent, actors)).toList());
    }

    CaseViews.UpdateList updates(StaffCase c) {
        List<Update> all = updates.ofCase(c.id());
        Map<Long, Picture> photos = photosByMedia(c.id());
        Map<Long, StaffAccess.Actor> actors = updateAuthors(all);
        List<CaseViews.Update> views = new ArrayList<>();
        for (Update update : all) {
            views.add(update(c, update, photos, actors));
        }
        return new CaseViews.UpdateList(views);
    }

    CaseViews.Update update(StaffCase c, long updateId) {
        Update update = updates.byId(updateId).orElseThrow();
        return update(c, update, photosByMedia(c.id()), updateAuthors(List.of(update)));
    }

    private CaseViews.Update update(StaffCase c, Update update, Map<Long, Picture> photos, Map<Long, StaffAccess.Actor> actors) {
        Picture photo = update.photoMediaId() == null ? null : photos.get(update.photoMediaId());
        String writtenIn = update.writtenIn() != null ? update.writtenIn() : (update.textEn() != null ? "en" : "fr");
        return new CaseViews.Update(update.publicId(), c.code(), new CaseViews.Text(update.textEn(), update.textFr()), writtenIn,
                Timestamps.format(update.postedAt()), Timestamps.format(update.editedAt()), Timestamps.format(update.removedAt()),
                update.authorAccountId() == null ? null : actor(actors.get(update.authorAccountId())),
                photo == null ? null : picture(photo),
                update.photoMediaId() == null ? null : new CaseViews.Text(update.photoAltEn(), update.photoAltFr()));
    }

    private Map<Long, Picture> photosByMedia(long caseId) {
        Map<Long, Picture> byMedia = new java.util.HashMap<>();
        pictures.ofCase(caseId).forEach(picture -> byMedia.put(picture.mediaId(), picture));
        return byMedia;
    }

    private Map<Long, StaffAccess.Actor> updateAuthors(List<Update> all) {
        Set<Long> ids = new HashSet<>();
        all.forEach(update -> {
            if (update.authorAccountId() != null) {
                ids.add(update.authorAccountId());
            }
        });
        return staff.actors(ids);
    }

    static CaseViews.Picture picture(Picture p) {
        String extension = p.format().equals("jpeg") ? "jpg" : "png";
        String kind = p.kind();
        return new CaseViews.Picture(p.publicId(), kind, kind.equals("gallery") ? p.position() : null,
                new CaseViews.Text(p.altEn(), p.altFr()), p.format(), p.width(), p.height(), p.bytes(), Timestamps.format(p.uploadedAt()),
                p.token() != null, MediaPath.of(p.token(), extension, MediaPath.DISPLAY), MediaPath.of(p.token(), extension, MediaPath.THUMBNAIL));
    }

    private static CaseViews.Consent consent(Consent consent, Map<Long, StaffAccess.Actor> actors) {
        return new CaseViews.Consent(consent.story(), consent.name(), consent.pictures(), consent.picturesInEmails(), consent.guardian(),
                consent.givenOn().toString(), Timestamps.format(consent.attestedAt()),
                consent.attestedBy() == null ? null : actor(actors.get(consent.attestedBy())));
    }

    private static CaseViews.Actor actor(StaffAccess.Actor actor) {
        // An account that no longer exists has no name to show: null, as for a case from before 0.9.0.
        return actor == null || actor.displayName() == null ? null : new CaseViews.Actor(actor.publicId(), actor.displayName());
    }
}
