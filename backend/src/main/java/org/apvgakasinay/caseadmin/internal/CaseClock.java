package org.apvgakasinay.caseadmin.internal;

import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * "Now" for case administration, in whole seconds: the instant of a change, of an attestation, of a
 * token issued or retired, of a deadline sweep. The real time in every profile;
 * only the automated tests move it, by supplying a time source.
 */
@Component
public class CaseClock {

    private final InstantSource source;

    public CaseClock(ObjectProvider<InstantSource> source) {
        this.source = source.getIfAvailable(InstantSource::system);
    }

    public Instant now() {
        return source.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
