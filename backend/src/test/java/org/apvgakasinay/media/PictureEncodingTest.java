package org.apvgakasinay.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.TimeUnit;
import org.apvgakasinay.donations.Pictures;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * The site's one picture encoder and its bound, with the limits each kind of picture gives it:
 * a screenshot up to 2,400 pixels, a team photo up to 800 and at least 200 on its shorter side.
 */
class PictureEncodingTest {

    @Test
    void theLongerSideFitsTheLimitAndASmallerPictureIsNeverEnlarged() throws Exception {
        PictureEncoding.Encoded large = PictureEncoding.reencode(Pictures.jpeg(1600, 1200), 800, 200);
        assertThat(large.width()).isEqualTo(800);
        assertThat(large.height()).isEqualTo(600);
        assertThat(large.format()).isEqualTo("jpeg");

        PictureEncoding.Encoded tall = PictureEncoding.reencode(Pictures.png(300, 1500), 800, 200);
        assertThat(tall.width()).isEqualTo(160);
        assertThat(tall.height()).isEqualTo(800);

        PictureEncoding.Encoded small = PictureEncoding.reencode(Pictures.png(250, 220), 800, 200);
        assertThat(small.width()).isEqualTo(250);
        assertThat(small.height()).isEqualTo(220);
    }

    @Test
    void aPictureBelowTheShortestSideIsRefusedWhateverItsLongerSide() throws Exception {
        assertThatThrownBy(() -> PictureEncoding.reencode(Pictures.png(199, 1000), 800, 200)).isInstanceOf(PictureEncoding.Invalid.class);
        assertThatThrownBy(() -> PictureEncoding.reencode(Pictures.png(150, 150), 800, 200)).isInstanceOf(PictureEncoding.Invalid.class);
        // A screenshot has no shortest side.
        assertThat(PictureEncoding.reencode(Pictures.png(2, 2), 2400, 1).width()).isEqualTo(2);
    }

    @Test
    void theBoundIsOneForTheWholeSite() throws Exception {
        PictureDecoder decoder = new PictureDecoder(new MockEnvironment()
                .withProperty("apv.donations.brakes.decodes", "2").withProperty("apv.donations.brakes.decode-wait-millis", "50"));
        assertThat(decoder.permits().availablePermits()).isEqualTo(2);
        decoder.permits().acquire(2);
        try {
            assertThatThrownBy(() -> decoder.reencode(Pictures.png(300, 300), 800, 200)).isInstanceOf(PictureDecoder.Busy.class);
        } finally {
            decoder.permits().release(2);
        }
        assertThat(decoder.reencode(Pictures.png(300, 300), 800, 200).width()).isEqualTo(300);
        // Every place is given back once the work has ended.
        assertThat(decoder.permits().tryAcquire(2, 1, TimeUnit.SECONDS)).isTrue();
        decoder.permits().release(2);
    }
}
