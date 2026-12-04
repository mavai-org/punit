package org.mavai.punit.lm;

/**
 * The provider rejected the request — a defect, never a sample. A
 * client-side error status (a rejected schema, an unknown model id, an
 * expired credential) says the <em>request</em> was wrong, not that
 * the service is stochastic — counting it as failed samples would
 * render a verdict about nothing. The abort must be investigable, so
 * this carries the service, the provider, the status, and the response
 * body instead of a bare status line.
 *
 * <p>An HTTP 429 is not a rejection: the request was sound and came
 * too fast, which is a failed delivery.
 */
class ProviderResponseException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private final String provider;
    private final int status;
    private final String detail;

    ProviderResponseException(String service, String provider, int status, String detail) {
        super("service '" + service + "': provider '" + provider + "' returned HTTP " + status
                + " — a defect, not a sample; the run is aborted. The provider said: "
                + said(detail));
        this.provider = provider;
        this.status = status;
        this.detail = detail;
    }

    String provider() {
        return provider;
    }

    int status() {
        return status;
    }

    /** The provider's own message, or a statement that it gave none. */
    String said() {
        return said(detail);
    }

    private static String said(String detail) {
        return detail == null || detail.isEmpty() ? "(empty body)" : detail;
    }
}
