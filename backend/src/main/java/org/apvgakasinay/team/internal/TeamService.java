package org.apvgakasinay.team.internal;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.media.MediaPath;
import org.apvgakasinay.media.PictureDecoder;
import org.apvgakasinay.media.PictureEncoding;
import org.apvgakasinay.media.StoredFiles;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.apvgakasinay.shared.Timestamps;
import org.apvgakasinay.team.internal.TeamRepository.Member;
import org.apvgakasinay.team.internal.TeamRepository.Photo;
import org.apvgakasinay.team.internal.TeamViews.Detail;
import org.apvgakasinay.team.internal.TeamViews.PublicList;
import org.apvgakasinay.team.internal.TeamViews.Roster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The team of the About page (contract/team-members.md): the public list, and the ten
 * operations by which the super administrator manages it.
 *
 * <p>Each operation is one transaction that does all of its work, its audit record included,
 * and reads the caller's account again under a lock first (I&S 6.3): a member, its texts, its
 * place, its publication, its attestation, its photo and that photo's public token change
 * together or not at all. A refusal is recorded after that transaction has ended, in one of its
 * own, so no request ever holds two connections. The per-account counters are advanced before,
 * by the controller.
 *
 * <p>A photo is read from the request, decoded and written to the storage service while no
 * transaction is open: only then is the transaction opened that makes it the member's photo.
 * Nothing is asked of the database once that transaction has committed, and the answer is built
 * inside it.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class TeamService {

    private static final Logger LOG = LoggerFactory.getLogger(TeamService.class);

    static final String PERMISSION = "team.manage";
    static final int MAX_MEMBERS = 24;
    /** The stored photo fits 800 by 800 pixels, and the photo as sent is at least 200 pixels on its shorter side (decision 2). */
    static final int PHOTO_SIDE = 800;
    static final int PHOTO_MIN_SIDE = 200;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    /** A refusal of the operation's own rules: answered, and recorded once the transaction has rolled back. */
    private static final class Refused extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient ApiException answer;
        private final transient TeamAudit.Details details;
        private final String event;

        Refused(ApiException answer, String event, TeamAudit.Details details) {
            super(answer.getMessage(), null, false, false);
            this.answer = answer;
            this.event = event;
            this.details = details;
        }
    }

    private final TeamRepository members;
    private final TeamPhotoStore store;
    private final StaffAccess staff;
    private final TeamAudit audit;
    private final TeamClock clock;
    private final PictureDecoder decoder;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    TeamService(TeamRepository members, TeamPhotoStore store, StaffAccess staff, TeamAudit audit, TeamClock clock, PictureDecoder decoder,
                PlatformTransactionManager transactions) {
        this.members = members;
        this.store = store;
        this.staff = staff;
        this.audit = audit;
        this.clock = clock;
        this.decoder = decoder;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    // ------------------------------------------------------------------ answers

    static ApiException memberNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "team_member_not_found", "Member not found");
    }

    static ApiException photoNotFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "team_photo_not_found", "No photo for this member");
    }

    private static ApiException stateConflict() {
        return ApiException.of(HttpStatus.CONFLICT, "team_state_conflict", "The member is not in the required state");
    }

    private static ApiException attestationRequired() {
        return ApiException.of(HttpStatus.CONFLICT, "team_attestation_required", "A photo for a published member needs its attestation");
    }

    private static ApiException incomplete() {
        return ApiException.of(HttpStatus.CONFLICT, "team_member_incomplete", "A public photo needs a photo and its description in both languages");
    }

    private static ApiException limitReached() {
        return ApiException.of(HttpStatus.CONFLICT, "team_limit_reached", "There are already " + MAX_MEMBERS + " members");
    }

    private static ApiException photoInvalid() {
        return ApiException.of(HttpStatus.BAD_REQUEST, "team_photo_invalid", "The picture is not a JPEG or PNG that can be used");
    }

    private static ApiException unavailable(long retryAfterSeconds) {
        return ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", "Temporarily unavailable")
                .header("Retry-After", String.valueOf(retryAfterSeconds));
    }

    /** A change refused by a rule of the operation, with the member it concerns when there is one. */
    private static Refused rule(String operation, Member member, ApiException answer) {
        return new Refused(answer, "team.change_refused", TeamAudit.details().member(member == null ? null : member.publicId())
                .put("operation", operation).put("rule", answer.code()));
    }

    /**
     * Runs one change in its transaction. A refusal of a rule rolls it back, and is then recorded
     * in a transaction of its own, before it is answered.
     */
    private <T> T change(ApiCaller caller, TransactionCallback<T> work) {
        try {
            return transaction.execute(work);
        } catch (Refused refused) {
            audit.refused(refused.event, caller, refused.details);
            throw refused.answer;
        }
    }

    // ------------------------------------------------------------------ the public read

    /** {@code GET /team}: the published members in display order. One snapshot. */
    public PublicList published() {
        return reading.execute(status -> new PublicList(members.published().stream()
                .map(member -> new TeamViews.PublicMember(member.name(), new TeamViews.Text(member.titleEn(), member.titleFr()),
                        TeamViews.Text.of(member.bioEn(), member.bioFr()),
                        member.photo() == null ? null : new TeamViews.PublicPhoto(publicUrl(member.photo()), member.photo().width(),
                                member.photo().height(), new TeamViews.Text(member.altEn(), member.altFr()))))
                .toList()));
    }

    // ------------------------------------------------------------------ reads

    /** Every member, published or not. */
    public Roster roster(ApiCaller caller) {
        return transaction.execute(status -> {
            staff.require(caller, PERMISSION);
            return roster();
        });
    }

    /** The stored photo of a member, for the screen that manages the team. */
    public TeamViews.StoredPhoto photo(String publicId, ApiCaller caller) {
        Photo photo = transaction.execute(status -> {
            staff.require(caller, PERMISSION);
            Member member = members.byPublicId(publicId).orElseThrow(TeamService::memberNotFound);
            if (member.photo() == null) {
                throw photoNotFound();
            }
            return member.photo();
        });
        // Read once the transaction has given its connection back.
        byte[] bytes = store.available() ? store.read(photo.storageKey()).orElse(null) : null;
        if (bytes == null) {
            throw photoNotFound();
        }
        return new TeamViews.StoredPhoto(bytes, photo.format(), "member-photo." + extension(photo.format()));
    }

    // ------------------------------------------------------------------ changes

    /** Creates a member, unpublished, last in the order. */
    public Detail create(TeamText text, ApiCaller caller) {
        return change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            members.lockMembership();
            int count = members.count();
            if (count >= MAX_MEMBERS) {
                throw rule("create", null, limitReached());
            }
            Instant now = clock.now();
            String publicId = newPublicId();
            members.insert(publicId, text, count + 1, now);
            audit.changed("team.member_created", caller, actor.id(), TeamAudit.details().member(publicId));
            return detail(publicId);
        });
    }

    /** Replaces the name and the texts of a member. Its photo, place and publication stay as they are. */
    public Detail edit(String publicId, TeamText text, ApiCaller caller) {
        return change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
            if (text.altEn() == null && member.photoPublic()) {
                // A public picture always has its description (5.4).
                throw rule("edit", member, incomplete());
            }
            List<String> changed = new ArrayList<>();
            if (!member.name().equals(text.name())) {
                changed.add("name");
            }
            if (!member.titleEn().equals(text.titleEn()) || !member.titleFr().equals(text.titleFr())) {
                changed.add("title");
            }
            if (!Objects.equals(member.bioEn(), text.bioEn()) || !Objects.equals(member.bioFr(), text.bioFr())) {
                changed.add("bio");
            }
            if (!Objects.equals(member.altEn(), text.altEn()) || !Objects.equals(member.altFr(), text.altFr())) {
                changed.add("photoAlt");
            }
            members.updateText(member.id(), text, clock.now());
            TeamAudit.Details details = TeamAudit.details().member(publicId).put("fields", String.join(",", changed))
                    .put("published", member.published());
            if (member.published() && changed.contains("name")) {
                // Public at this instant: the name the member now appears under.
                details.put("name", text.name());
            }
            audit.changed("team.member_edited", caller, actor.id(), details);
            return detail(publicId);
        });
    }

    /** Gives every member its place, in the order given. The list is every member exactly once. */
    public Roster order(List<String> publicIds, ApiCaller caller) {
        return change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            members.lockMembership();
            List<Member> all = members.all();
            Map<String, Long> ids = new HashMap<>();
            all.forEach(member -> ids.put(member.publicId(), member.id()));
            if (publicIds.size() != all.size() || !ids.keySet().equals(new HashSet<>(publicIds))) {
                // A member was created or deleted meanwhile: the screen reads the list again.
                throw rule("order", null, stateConflict());
            }
            Instant now = clock.now();
            for (int place = 0; place < publicIds.size(); place++) {
                members.setPosition(ids.get(publicIds.get(place)), place + 1, now);
            }
            audit.changed("team.order_set", caller, actor.id(), TeamAudit.details().put("order", String.join(",", publicIds)));
            return roster();
        });
    }

    /**
     * Publishes a member with the attestation of the signed-in person: it agreed to appear, and,
     * when {@code coversPhoto}, to show its stored photo, which becomes public at a new address.
     */
    public Detail publish(String publicId, boolean coversPhoto, ApiCaller caller) {
        return change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
            if (member.published()) {
                throw rule("publish", member, stateConflict());
            }
            if (coversPhoto && (member.photo() == null || !member.hasPhotoAlt())) {
                throw rule("publish", member, incomplete());
            }
            Instant now = clock.now();
            members.publish(member.id(), actor.id(), coversPhoto, now);
            if (coversPhoto) {
                members.makePublic(member.id(), newToken(), now);
            }
            audit.changed("team.member_published", caller, actor.id(), TeamAudit.details().member(publicId)
                    .put("name", member.name()).put("covers_photo", coversPhoto).put("bio_shown", member.bioEn() != null));
            return detail(publicId);
        });
    }

    /** Takes a member off the About page. Its public photo address is retired at once; its attestation ends. */
    public Detail unpublish(String publicId, ApiCaller caller) {
        return change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
            if (!member.published()) {
                throw rule("unpublish", member, stateConflict());
            }
            Instant now = clock.now();
            boolean photoWasPublic = member.photoPublic();
            if (photoWasPublic) {
                members.retire(member.id(), member.photo().publicToken(), now);
            }
            members.unpublish(member.id(), now);
            audit.changed("team.member_unpublished", caller, actor.id(), TeamAudit.details().member(publicId).put("photo_retired", photoWasPublic));
            return detail(publicId);
        });
    }

    /** Deletes a member and its photo for good. The members after it move up one place. */
    public void delete(String publicId, ApiCaller caller) {
        String discarded = change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            members.lockMembership();
            Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
            Instant now = clock.now();
            String key = null;
            if (member.photo() != null) {
                if (member.photoPublic()) {
                    members.retire(member.id(), member.photo().publicToken(), now);
                }
                key = member.photo().storageKey();
                members.discard(key, now);
            }
            members.delete(member.id());
            members.closeGapAfter(member.position());
            audit.changed("team.member_deleted", caller, actor.id(), TeamAudit.details().member(publicId)
                    .put("was_published", member.published()).put("had_photo", member.photo() != null));
            return key;
        });
        removeFile(discarded);
    }

    /** Removes the photo of a member. A public one stops answering at once; the member stays published, without a photo. */
    public Detail removePhoto(String publicId, ApiCaller caller) {
        Removed removed = change(caller, status -> {
            StaffAccess.Actor actor = staff.require(caller, PERMISSION);
            Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
            if (member.photo() == null) {
                throw rule("remove_photo", member, photoNotFound());
            }
            Instant now = clock.now();
            boolean wasPublic = member.photoPublic();
            if (wasPublic) {
                members.retire(member.id(), member.photo().publicToken(), now);
            }
            members.discard(member.photo().storageKey(), now);
            members.deletePhoto(member.id());
            if (member.published() && Boolean.TRUE.equals(member.coversPhoto())) {
                // The attestation was for a picture that is gone.
                members.attestationCoversNoPhoto(member.id(), now);
            } else {
                members.touch(member.id(), now);
            }
            audit.changed("team.photo_removed", caller, actor.id(), TeamAudit.details().member(publicId).put("was_public", wasPublic));
            return new Removed(detail(publicId), member.photo().storageKey());
        });
        removeFile(removed.storageKey());
        return removed.detail();
    }

    private record Removed(Detail detail, String storageKey) {

        @Override
        public String toString() {
            return "Removed[not shown]";
        }
    }

    /**
     * Uploads the photo of a member, or replaces it (contract/team-members.md, 5.4 and 6.3).
     *
     * <p>For a member that is not published, the photo is stored private. For a published member
     * the request must carry the attestation for this picture ({@code attested}); then, in one
     * transaction, the photo is stored and public at a new address, the previous address is
     * retired, and the attestation of the member is replaced by this one.
     *
     * @param attested whether {@code X-Photo-Consent-Attested: true} was sent; any other value was refused at step 7
     * @param body     the request body, not yet read
     */
    public Detail upload(String publicId, boolean attested, InputStream body, ApiCaller caller) throws IOException {
        // Step 8, in the contract's order. The member, its state and the rules first: read in a
        // snapshot that holds no lock, so nothing is read, decoded or stored for a refused upload.
        Member seen = reading.execute(status -> members.byPublicId(publicId)).orElseThrow(TeamService::memberNotFound);
        ApiException refusal = uploadRule(seen, attested);
        if (refusal != null) {
            Refused refused = rule("upload_photo", seen, refusal);
            audit.refused(refused.event, caller, refused.details);
            throw refusal;
        }
        if (!store.available()) {
            throw unavailable(600);
        }

        // Only now is the body read, and never past the limit.
        byte[] sent = body.readNBytes(ApiOperation.IMAGE_MAX_BYTES + 1);
        if (sent.length > ApiOperation.IMAGE_MAX_BYTES) {
            throw ApiException.of(HttpStatus.PAYLOAD_TOO_LARGE, "payload_too_large", "Picture too large");
        }
        PictureEncoding.Encoded picture;
        try {
            picture = decoder.reencode(sent, PHOTO_SIDE, PHOTO_MIN_SIDE);
        } catch (PictureDecoder.Busy busy) {
            throw unavailable(5);
        } catch (PictureEncoding.Invalid invalid) {
            audit.refused("team.photo_refused", caller, TeamAudit.details().member(publicId).put("reason", "content"));
            throw photoInvalid();
        }

        String key = StoredFiles.newKey(picture.format());
        // From before the file exists until its row is committed or given up, the sweep leaves this key alone.
        store.attaching(key);
        try {
            store.write(key, picture.bytes());
            Uploaded uploaded;
            try {
                uploaded = change(caller, status -> attach(publicId, attested, key, picture, caller));
            } catch (RuntimeException failure) {
                // The file goes with the row that was not stored. When the connection was lost during
                // the commit, nobody can say whether the row is stored: the file is kept, and if the
                // row is not there the sweep holds it and then removes it (TeamPhotoSweep).
                if (!DatabaseUnavailable.commitOutcomeUnknown(failure)) {
                    store.delete(key);
                }
                throw failure;
            }
            removeFile(uploaded.previousKey());
            return uploaded.detail();
        } finally {
            store.attached(key);
        }
    }

    private record Uploaded(Detail detail, String previousKey) {

        @Override
        public String toString() {
            return "Uploaded[not shown]";
        }
    }

    /** The upload's transaction: everything is read again under the member's lock, and decided again. */
    private Uploaded attach(String publicId, boolean attested, String key, PictureEncoding.Encoded picture, ApiCaller caller) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        Member member = members.lock(publicId).orElseThrow(TeamService::memberNotFound);
        ApiException refusal = uploadRule(member, attested);
        if (refusal != null) {
            // The member was published or unpublished, or lost its description, while the picture was decoded.
            throw rule("upload_photo", member, refusal);
        }
        Instant now = clock.now();
        Photo previous = member.photo();
        if (previous != null) {
            if (previous.publicToken() != null) {
                members.retire(member.id(), previous.publicToken(), now);
            }
            members.discard(previous.storageKey(), now);
        }
        byte[] sha256 = sha256(picture.bytes());
        members.storePhoto(member.id(), new Photo(key, picture.format(), picture.width(), picture.height(), picture.bytes().length, sha256, now, null));
        TeamAudit.Details details = TeamAudit.details().member(publicId).put("format", picture.format()).put("width", picture.width())
                .put("height", picture.height()).put("bytes", picture.bytes().length).put("sha256", HexFormat.of().formatHex(sha256))
                .put("replaced", previous != null);
        if (member.published()) {
            members.makePublic(member.id(), newToken(), now);
            members.attestAgain(member.id(), actor.id(), true, now);
            details.put("published", true).put("attestation", "photo").put("name", member.name())
                    .put("previous_address_retired", previous != null && previous.publicToken() != null);
        } else {
            members.touch(member.id(), now);
        }
        audit.changed("team.photo_uploaded", caller, actor.id(), details);
        return new Uploaded(detail(publicId), previous == null ? null : previous.storageKey());
    }

    /** Whether a photo may be sent for this member with or without the attestation, as 5.4 decides it. Null when it may. */
    private static ApiException uploadRule(Member member, boolean attested) {
        if (member.published() && !attested) {
            return attestationRequired();
        }
        if (!member.published() && attested) {
            return stateConflict();
        }
        if (member.published() && !member.hasPhotoAlt()) {
            return incomplete();
        }
        return null;
    }

    // ------------------------------------------------------------------ building answers

    private Roster roster() {
        List<Member> all = members.all();
        Map<Long, StaffAccess.Actor> actors = actors(all);
        return new Roster(all.stream().map(member -> detail(member, actors)).toList());
    }

    private Detail detail(String publicId) {
        Member member = members.byPublicId(publicId).orElseThrow(TeamService::memberNotFound);
        return detail(member, actors(List.of(member)));
    }

    private Map<Long, StaffAccess.Actor> actors(List<Member> all) {
        Set<Long> ids = new HashSet<>();
        all.forEach(member -> {
            if (member.attestedBy() != null) {
                ids.add(member.attestedBy());
            }
        });
        return ids.isEmpty() ? Map.of() : staff.actors(ids);
    }

    private static Detail detail(Member member, Map<Long, StaffAccess.Actor> actors) {
        Photo photo = member.photo();
        TeamViews.PhotoInfo photoInfo = photo == null ? null : new TeamViews.PhotoInfo(photo.format(), photo.width(), photo.height(),
                photo.bytes(), Timestamps.format(photo.uploadedAt()), photo.publicToken() != null,
                photo.publicToken() == null ? null : publicUrl(photo));
        TeamViews.Consent consent = null;
        if (member.published()) {
            StaffAccess.Actor actor = actors.get(member.attestedBy());
            consent = new TeamViews.Consent(Timestamps.format(member.attestedAt()),
                    actor == null ? null : new TeamViews.Actor(actor.publicId(), actor.displayName()), Boolean.TRUE.equals(member.coversPhoto()));
        }
        return new Detail(member.publicId(), member.name(), new TeamViews.Text(member.titleEn(), member.titleFr()),
                TeamViews.Text.of(member.bioEn(), member.bioFr()), TeamViews.Text.of(member.altEn(), member.altFr()), photoInfo,
                member.position(), member.published(), member.published() ? Timestamps.format(member.publishedAt()) : null, consent,
                Timestamps.format(member.createdAt()), Timestamps.format(member.updatedAt()));
    }

    static String publicUrl(Photo photo) {
        return MediaPath.of(photo.publicToken(), extension(photo.format()), MediaPath.DISPLAY);
    }

    static String extension(String format) {
        return format.equals("jpeg") ? "jpg" : "png";
    }

    // ------------------------------------------------------------------ the rest

    /** Removes a file whose row is gone, once that has committed. If it cannot be removed now, the sweep removes it. */
    private void removeFile(String storageKey) {
        if (storageKey == null || !store.available()) {
            return;
        }
        try {
            store.delete(storageKey);
        } catch (RuntimeException failure) {
            LOG.warn("A team photo that is no longer used could not be removed now; the daily sweep removes it: {}", failure.getClass().getSimpleName());
        }
    }

    private String newPublicId() {
        StringBuilder id = new StringBuilder("mem_");
        for (int i = 0; i < 22; i++) {
            id.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return id.toString();
    }

    /** A new public token: 128 random bits, never one that was issued before (M&P section 4). */
    private String newToken() {
        while (true) {
            byte[] bytes = new byte[16];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (!members.tokenEverIssued(token)) {
                return token;
            }
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
