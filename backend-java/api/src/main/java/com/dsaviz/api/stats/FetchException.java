package com.dsaviz.api.stats;

/** A platform could not provide a handle's stats. */
public class FetchException extends Exception {

    public enum Reason {
        /** The platform says the handle does not exist. */
        NOT_FOUND,
        /** The platform failed, timed out, refused or rate-limited us: try again later. */
        UNAVAILABLE
    }

    private final Reason reason;

    public FetchException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public FetchException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public static FetchException notFound(String platform, String handle) {
        return new FetchException(Reason.NOT_FOUND, "no " + platform + " user named \"" + handle + "\"");
    }

    public static FetchException unavailable(String platform, String why) {
        return new FetchException(Reason.UNAVAILABLE, platform + " is not responding right now (" + why + "); try again later");
    }
}
