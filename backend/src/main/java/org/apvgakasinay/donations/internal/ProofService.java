package org.apvgakasinay.donations.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import org.apvgakasinay.media.PictureDecoder;
import org.apvgakasinay.media.PictureEncoding;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The proof of a disbursement (contract/money-out.md 3.2): a picture with the rules of payment
 * evidence, stored in the evidence directory under a random key and known to its sweep.
 *
 * <p>In the order of MO 11: the disbursement exists and its case is not withdrawn, checked in a
 * transaction of its own before anything is read; then somewhere to store it and room left;
 * then the body, never read past the limit; then the decoder (503) and the picture (400). The
 * file is written before its row, and its row is written under a shared lock on the case, so a
 * withdrawal at the same moment either comes first, and the upload is refused, or waits for it
 * and then marks the new proof gone. No database transaction is held while a picture is read or
 * decoded.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class ProofService {

    private final MoneyService money;
    private final EvidenceStore store;
    private final Brakes brakes;
    private final PictureDecoder decoder;
    private final TransactionTemplate transaction;

    ProofService(MoneyService money, EvidenceStore store, Brakes brakes, PictureDecoder decoder, PlatformTransactionManager transactions) {
        this.money = money;
        this.store = store;
        this.brakes = brakes;
        this.decoder = decoder;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Stores the proof sent for a disbursement, replacing an earlier one.
     *
     * @param entryId a well-formed ledger entry identifier; whether it is a disbursement is decided here
     * @param body    the request body, not yet read
     */
    public MoneyViews.StaffDisbursement upload(String entryId, InputStream body, ApiCaller caller) throws IOException {
        transaction.execute(status -> money.beforeProof(entryId, caller));

        if (!store.available()) {
            throw Brakes.unavailable(600);
        }
        brakes.beforeEvidence(caller);

        byte[] sent = body.readNBytes(ApiOperation.IMAGE_MAX_BYTES + 1);
        if (sent.length > ApiOperation.IMAGE_MAX_BYTES) {
            throw ApiException.of(HttpStatus.PAYLOAD_TOO_LARGE, "payload_too_large", "Picture too large");
        }
        EvidenceImages.Encoded picture;
        try {
            // At most 40 million pixels, re-encoded from its pixels, metadata dropped (DL 4.1).
            PictureEncoding.Encoded encoded = decoder.reencode(sent, EvidenceImages.MAX_SIDE, EvidenceImages.MIN_SHORTER_SIDE);
            picture = new EvidenceImages.Encoded(encoded.bytes(), encoded.format(), encoded.width(), encoded.height());
        } catch (PictureDecoder.Busy busy) {
            throw brakes.decodersBusy(caller);
        } catch (PictureEncoding.Invalid invalid) {
            throw money.proofContentRefused(entryId, caller);
        }

        String key = EvidenceStore.newKey(picture.format());
        byte[] sha256 = DonationKeys.sha256(picture.bytes());
        // From before the file exists until its row is committed or given up, the sweep leaves this key alone.
        store.attaching(key);
        try {
            store.write(key, picture.bytes());
            Optional<String> replaced;
            try {
                replaced = transaction.execute(status -> money.attachProof(entryId, key, picture, sha256, caller));
            } catch (RuntimeException failure) {
                // When nobody can say whether the row is stored, the file is kept: the evidence sweep
                // holds it, then removes it if no row names it (EvidenceSweep).
                if (!DatabaseUnavailable.commitOutcomeUnknown(failure)) {
                    store.delete(key);
                }
                throw failure;
            }
            if (replaced != null && replaced.isPresent()) {
                // The replaced proof's row is marked gone: its file goes now, or with the next sweep.
                try {
                    store.delete(replaced.get());
                } catch (RuntimeException failure) {
                    // The sweep deletes the file of a row marked gone.
                }
            }
        } finally {
            store.attached(key);
        }
        return transaction.execute(status -> money.disbursementView(money.disbursementEntry(entryId)));
    }
}
