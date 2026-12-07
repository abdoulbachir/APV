package org.apvgakasinay.siteadmin.internal;

import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** "Now" for site administration: the system clock, unless tests provide another (a contact message's arrival, SI 5.4). */
@Component
public class SiteAdminClock {

    private final InstantSource source;

    public SiteAdminClock(ObjectProvider<InstantSource> source) {
        this.source = source.getIfAvailable(InstantSource::system);
    }

    public Instant now() {
        return source.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
