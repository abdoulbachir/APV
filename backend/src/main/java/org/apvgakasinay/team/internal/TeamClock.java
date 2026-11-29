package org.apvgakasinay.team.internal;

import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * "Now" for the team module, in whole seconds: the instant of a change, of an attestation, of a
 * token issued or retired, and the age of a file for the sweep. The real time in every profile;
 * only the automated tests move it, by supplying a time source.
 */
@Component
public class TeamClock {

    private final InstantSource source;

    public TeamClock(ObjectProvider<InstantSource> source) {
        this.source = source.getIfAvailable(InstantSource::system);
    }

    public Instant now() {
        return source.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
