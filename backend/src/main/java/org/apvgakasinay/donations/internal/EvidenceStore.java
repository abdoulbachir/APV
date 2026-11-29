package org.apvgakasinay.donations.internal;

import org.apvgakasinay.media.StoredFiles;
import org.springframework.stereotype.Component;

/**
 * Where screenshots are kept (contract/donation-lifecycle.md, 4.3): a private directory outside
 * anything the web server or the public picture route can reach, named by APV_EVIDENCE_ROOT.
 * The files, their keys and the holding area are those of the storage service
 * ({@link StoredFiles}).
 */
@Component
public class EvidenceStore extends StoredFiles {

    EvidenceStore(DonationSettings settings) {
        super(settings.evidenceRoot());
        if (settings.evidenceRoot() == null) {
            org.slf4j.LoggerFactory.getLogger(EvidenceStore.class).warn(
                    "APV_EVIDENCE_ROOT is not set: gifts can be reported, but no screenshot can be attached until it names a private directory");
        }
    }
}
