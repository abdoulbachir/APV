package org.apvgakasinay.shared;

/** For unit tests outside this package: opens and closes a request on the test's thread, as the outermost filter does. */
public final class InARequest {

    private InARequest() {
    }

    public static void begin(String requestId) {
        RequestWork.beginRequest(requestId);
    }

    public static void end() {
        RequestWork.endRequest();
    }
}
